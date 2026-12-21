# 법인카드 정산 시스템 CD 배포 및 운영 서버 구축 가이드

이 문서는 Docker Compose(8개 상시 컨테이너 + 일회성 `db-migrate`) 및 Nginx HTTPS 인프라를 기반으로, GitHub Actions SSH 수동 CD 파이프라인, 운영 서버 사양 산정, Ubuntu 초기 설정, 프론트엔드 Docker 통합, 운영 보안 대책을 정리합니다.

---

## 1. CD 자동 배포 아키텍처

```mermaid
flowchart LR
  A["GitHub Actions\n(deploy-cd / workflow_dispatch)"] -->|1. 입력·Secrets 검증| B["Lightsail 임시 TCP 22\n(러너 IP/32만 개방)"]
  B -->|2. SSH 연결 확인\n(최대 5회×10초)| C["대상 ref 최신 deploy.sh\n임시 추출 후 1회 실행"]
  C -->|3. 스냅샷 & 빌드| D["현재 커밋 기록 +\n6개 앱 :rollback 태깅 +\ndocker compose build"]
  D -->|4. 배포 전 DB 백업| E["backup-db.sh\n(manifest + PG + Oracle)"]
  E -->|5. 볼륨 유지 업데이트| F["db-migrate 정상 종료(Exit 0) ->\n8개 상시 서비스 up -d"]
  F -->|6. 헬스체크| G{"앱 서버 4개 Actuator UP &\n나머지 서비스 정상 상태?"}
  G -->|Yes| H["last_good_commit 기록 +\ndangling 이미지 정리"]
  G -->|No| I["자동 롤백\n(:rollback 이미지 + 직전 커밋 +\nlast_backup 경고)"]
  H --> J["if: always()\n러너 IP 제거 & SSH 키 정리"]
  I --> J
```

### 설계 원칙
1. **수동 실행(`workflow_dispatch`) 및 기본 `dry_run=true`**: 시연/운영 데이터가 의도치 않게 변경되지 않도록 수동 실행만 허용하고 기본값을 `dry_run=true`로 유지합니다.
2. **데이터 볼륨 무손실 및 배포 전 자동 백업**: `docker compose down -v` 및 `docker volume prune`을 절대 사용하지 않으며, 서비스 업데이트 직전 `backup-db.sh`로 PostgreSQL·Oracle·행 수 매니페스트를 자동 백업하고 경로를 `last_backup`에 기록합니다.
3. **권한 분리 마이그레이션 (`db-migrate`)**: 스키마 계정(`CCS_OWNER`) 비밀번호는 일회성 `db-migrate` 컨테이너에만 주입하고, `backend` 런타임 컨테이너는 앱 계정(`CCS_APP`)만 사용합니다.
4. **신속한 자동 롤백**: 빌드 전 기존 6개 앱 이미지(`mock-card`, `mock-bank`, `mock-erp`, `backend`, `frontend`, `nginx`)를 `:rollback` 태그로 백업해 두므로, 헬스체크 실패 시 재빌드 없이 직전 정상 이미지와 커밋으로 즉시 복구합니다.
5. **동시 배포 방지**: `concurrency: group: deploy-${{ inputs.environment }}` (`cancel-in-progress: false`)로 중복 배포 충돌을 막습니다.
6. **보안 SSH 접속 및 임시 방화벽 정리**: `StrictHostKeyChecking=yes`와 `DEPLOY_SSH_KNOWN_HOSTS`로 MITM을 방지하고, 실행 직전 현재 러너 IP(`/32`)만 Lightsail TCP `22`에 추가한 뒤 `if: always()` 단계에서 실패 여부와 무관하게 즉시 제거합니다.

### 관련 파일
- 워크플로: `.github/workflows/deploy.yml`
- 배포 스크립트: `infra/scripts/deploy.sh`
- 운영 Compose 조합: `docker-compose.yml` + `docker-compose.prod.yml` (+ 호스트 TLS 마운트 시 `docker-compose.override.yml`)

---

## 2. GitHub Secrets 및 Environment 등록 목록

GitHub 저장소 **Settings → Environments**에서 `staging`, `production` 환경을 생성하고 아래 Secrets를 등록합니다. (`production` 환경에는 **Required reviewers** 수동 승인 규칙 활성화를 권장합니다.)

| Secret 이름 | 필수 여부 | 설명 | 생성 / 확인 방법 |
| --- | :---: | --- | --- |
| `DEPLOY_HOST` | 필수 | 운영 서버 공인 IP 또는 도메인 | 클라우드 콘솔 확인 (예: `203.0.113.10` 또는 `deploy.example.com`) |
| `DEPLOY_PORT` | 선택 | SSH 포트 (미등록 시 기본값 `22`) | SSH 포트 변경 시에만 등록 |
| `DEPLOY_USER` | 필수 | 서버 배포 전용 계정명 | Ubuntu 초기 설정에서 생성한 계정 (예: `deploy`) |
| `DEPLOY_SSH_KEY` | 필수 | 배포 전용 SSH 개인키 (Ed25519 권장) | `ssh-keygen -t ed25519 -C "github-actions-deploy" -f deploy_ed25519 -N ""` |
| `DEPLOY_SSH_KNOWN_HOSTS` | 필수 | 신뢰 경로로 지문 검증을 마친 대상 서버 SSH 호스트 공개키 | 아래 **SSH 호스트 키 지문 검증 절차** 참고 |
| `DEPLOY_PATH` | 필수 | 서버 내 저장소 절대 경로 (`..` 불가) | 예: `/opt/corporate-card-settlement` |
| `AWS_LIGHTSAIL_ACCESS_KEY_ID` | 선택 | Lightsail 임시 SSH 방화벽 개방·정리용 최소 권한 IAM 액세스 키 ID | `LIGHTSAIL_INSTANCE_NAME` 설정 시 필수 (`GetInstancePortStates`, `PutInstancePublicPorts`만 허용) |
| `AWS_LIGHTSAIL_SECRET_ACCESS_KEY` | 선택 | 위 최소 권한 IAM 사용자의 시크릿 액세스 키 | 위와 동일 |

- **Environment Variables** (Lightsail 임시 방화벽 사용 시): `AWS_DEPLOY_REGION` (예: `ap-southeast-2`), `LIGHTSAIL_INSTANCE_NAME` (예: `ccs-staging`)

### SSH 호스트 키 지문 검증 절차 (`DEPLOY_SSH_KNOWN_HOSTS`)
단순 `ssh-keyscan` 결과만 그대로 등록(TOFU)하면 최초 수집 시 중간자 공격(MITM)에 노출될 수 있습니다. 반드시 **신뢰 가능한 별도 경로(클라우드 콘솔 / 직렬 콘솔 / 이미 검증된 세션)**에서 지문을 대조한 뒤 등록합니다.

1. **운영 서버 내부(클라우드 웹 콘솔 등 신뢰 경로)**에서 실제 Ed25519 호스트 키 지문 확인:
   ```bash
   ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub -E sha256
   ```
2. **로컬 관리자 PC**에서 원격 호스트 키 수집 및 지문 출력:
   ```bash
   ssh-keyscan -p <PORT> -t ed25519 -H <DEPLOY_HOST> > /tmp/known_hosts.candidate
   ssh-keygen -lf /tmp/known_hosts.candidate -E sha256
   ```
3. 두 출력의 `SHA256:...` 지문이 **완전히 일치**함을 확인한 뒤 `/tmp/known_hosts.candidate` 내용을 GitHub Secret `DEPLOY_SSH_KNOWN_HOSTS`에 등록하고 임시 파일을 삭제합니다.

> **주의**: DB 비밀번호, `JWT_SECRET`, `SIM_BASIC_AUTH_PASSWORD` 등 런타임 애플리케이션 비밀값은 GitHub Secrets가 아닌 **운영 서버의 `/opt/corporate-card-settlement/.env` (`chmod 600`)**에서만 관리합니다.

---

## 3. 운영 서버 사양 산정 (CPU / RAM / 디스크)

통합 스택(8개 상시 컨테이너 + 일회성 `db-migrate`)의 런타임 및 서버 내 Gradle/Vite 빌드 피크 사용량을 기준으로 산정했습니다.

### 컨테이너별 리소스 배치 및 실측 (8개 상시 컨테이너 기준)
> **참고**: 아래 표는 AWS Lightsail Staging 서버(`ap-southeast-2`, 4 vCPU / 16 GiB RAM, ERP 정상·장애 복구·반대 분개 실연동 워크로드 기준)의 `docker stats` 실측 결과를 반영했습니다. JVM 4개 서비스와 `db-migrate`(`512m`)는 `JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"`로 컨테이너 한도 내에서 힙을 자동 제한하며, 모든 컨테이너에 `TZ=Asia/Seoul`을 적용합니다.

| 서비스 | 이미지 / 런타임 | `mem_limit` | Staging 유휴 실측 | AWS Staging 활성 실측 (`docker stats`) | 로컬 흐름 실측 (`docker stats`) | 디스크 (이미지 + 데이터) |
| --- | --- | :---: | :---: | :---: | :---: | --- |
| `oracle-db` | `gvenzl/oracle-free:23-slim-faststart` | `3g` | `2.11 GiB` | `2.118 GiB` (70.60%) | `2.25 GiB` (74.9%) | 6 ~ 12 GB |
| `postgres-db` | `postgres:16-alpine` | `512m` | `81 MiB` | `88.16 MiB` (17.22%) | `100 MiB` (19.6%) | 1 ~ 3 GB |
| `backend` | Spring Boot 3 / Java 17 | `1536m` | `325 MiB` | `263.2 MiB` (17.13%) | `308 MiB` (20.0%) | 1 ~ 2 GB |
| `mock-card` | Spring Boot 3 / Java 17 | `512m` | `209 MiB` | `192.6 MiB` (37.61%) | `201 MiB` (39.3%) | 1 GB |
| `mock-bank` | Spring Boot 3 / Java 17 | `512m` | `217 MiB` | `176.6 MiB` (34.50%) | `209 MiB` (40.7%) | 1 GB |
| `mock-erp` | Spring Boot 3 / Java 17 | `512m` | `212 MiB` | `188.3 MiB` (36.78%) | `201 MiB` (39.3%) | 1 GB |
| `frontend` | `nginx:1.27-alpine` (정적 SPA) | `128m` | `4.5 MiB` | `5.484 MiB` (4.28%) | `9.6 MiB` (7.5%) | 0.2 GB |
| `nginx` | `nginx:1.27-alpine` (리버스 프록시) | `128m` | `7.1 MiB` | `9.121 MiB` (7.13%) | `10.2 MiB` (8.0%) | 0.2 GB |
| 합계 / OS + Docker + 캐시 | Ubuntu 24.04 LTS + Docker | `6.75 GiB` (컨테이너 합) | 전체 `4.0 / 15 GiB` | 컨테이너 합 약 `3.04 GiB` (여유 충분) | — | 15 ~ 25 GB |

### 최소 사양 vs 권장 사양
| 구분 | CPU | RAM | 디스크 | 비고 |
| --- | --- | --- | --- | --- |
| **최소 사양 (Minimum)** | **4 vCPU** | **8 GB RAM** (+ 4 GB Swap 필수) | **50 GB SSD** | 시연·소규모 트래픽 기준. 동시 Gradle 빌드 시 Swap 활용 필요 |
| **권장 사양 (Recommended)** | **4 ~ 8 vCPU** | **16 GB RAM** | **80 ~ 100 GB NVMe SSD** | 무중단 재빌드, Oracle Free 안정 기동, 백업 파일 및 Docker 캐시 여유 확보 |

- **클라우드 인스턴스 예시**:
  - AWS EC2: 최소 `t3.large`(2 vCPU/8 GB — 빌드 시 CPU 크레딧 주의) → 권장 `t3.xlarge` 또는 `m6i.xlarge`(4 vCPU / 16 GB RAM) + gp3 80 GB
  - Oracle Cloud / GCP / Naver Cloud: 4 vCPU, 16 GB RAM, 80 GB SSD 동급 인스턴스
  - **아키텍처**: `x86_64 (amd64)` 권장 (`gvenzl/oracle-free` 및 Gradle/Node 이미지 호환성 최상; `arm64`도 지원)

---

## 4. Ubuntu 22.04 / 24.04 LTS 운영 서버 초기 설정 가이드

### 4.1 시스템 업데이트 및 Swap 설정 (8 GB RAM 서버 필수)
```bash
sudo apt-get update && sudo apt-get upgrade -y
sudo apt-get install -y ca-certificates curl gnupg git ufw fail2ban

# 4GB Swap 생성 (16GB 이상 서버는 선택)
sudo fallocate -l 4G /swapfile
sudo chmod 600 /swapfile
sudo mkswap /swapfile
sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
```

### 4.2 Docker Engine 및 Docker Compose v2 설치
`docker-compose.prod.yml`의 `!reset`, `!override` 문법 지원을 위해 **Docker Compose `v2.24.4+`**가 필수입니다.

```bash
sudo install -m 0755 -d /etc/apt/keyrings
curl -fsSL https://download.docker.com/linux/ubuntu/gpg | sudo gpg --dearmor -o /etc/apt/keyrings/docker.gpg
sudo chmod a+r /etc/apt/keyrings/docker.gpg

echo \
  "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.gpg] https://download.docker.com/linux/ubuntu \
  $(. /etc/os-release && echo "${VERSION_CODENAME}") stable" | \
  sudo tee /etc/apt/sources.list.d/docker.list > /dev/null

sudo apt-get update
sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo systemctl enable --now docker

# 버전 확인 (Docker 24.0+, Compose v2.24.4+ 필수)
docker --version
docker compose version
```

### 4.3 배포 전용 계정 생성 및 저장소 배치
```bash
sudo adduser --disabled-password --gecos "" deploy
sudo usermod -aG docker deploy

# GitHub Actions용 공개키 등록
sudo install -d -m 700 -o deploy -g deploy /home/deploy/.ssh
sudo tee /home/deploy/.ssh/authorized_keys > /dev/null <<'EOF'
<deploy_ed25519.pub 공개키 내용>
EOF
sudo chown deploy:deploy /home/deploy/.ssh/authorized_keys
sudo chmod 600 /home/deploy/.ssh/authorized_keys

# 저장소 클론
sudo install -d -o deploy -g deploy /opt/corporate-card-settlement
sudo -u deploy git clone https://github.com/card-settlement-team/corporate-card-settlement.git /opt/corporate-card-settlement
```

### 4.4 방화벽(UFW) 설정
운영 환경에서는 `22`(SSH), `80`(HTTP→HTTPS 리다이렉트), `443`(HTTPS)만 외부에 개방합니다. DB(`1521`, `5432`)와 내부 서비스(`8080`, `8081`, `8082`, `8083`, `3000`)는 `docker-compose.prod.yml`에서 호스트 포트 바인딩 자체를 제거(`!reset []`)하므로 Docker iptables 우회 노출도 차단됩니다.

```bash
sudo ufw default deny incoming
sudo ufw default allow outgoing
sudo ufw allow 22/tcp comment 'SSH'
sudo ufw allow 80/tcp comment 'HTTP redirect to HTTPS'
sudo ufw allow 443/tcp comment 'HTTPS Nginx Gateway'
sudo ufw enable
sudo ufw status verbose
```
> 클라우드 보안 그룹(AWS Security Group 등)에서도 인바운드 `22`(가능하면 관리자 IP/GitHub Actions 범위 제한), `80`, `443`만 허용합니다.

### 4.5 SSH 보안 강화
```bash
sudo tee /etc/ssh/sshd_config.d/99-hardening.conf > /dev/null <<'EOF'
PermitRootLogin no
PasswordAuthentication no
KbdInteractiveAuthentication no
PubkeyAuthentication yes
MaxAuthTries 4
ClientAliveInterval 300
ClientAliveCountMax 2
EOF

sudo sshd -t
sudo systemctl reload ssh

# Fail2ban 활성화
sudo systemctl enable --now fail2ban
```
> **주의**: 현재 SSH 세션은 유지한 채 새 터미널에서 `deploy` 계정 키 로그인을 확인한 뒤 종료하세요.

### 4.6 HTTPS 인증서 발급 및 자동 갱신 (Let's Encrypt Certbot)
도메인 DNS A 레코드가 서버 공인 IP를 가리키도록 설정한 뒤 인증서를 발급합니다.

```bash
sudo apt-get install -y certbot

# 최초 발급 (80 포트가 비어 있는 초기 상태에서 standalone 방식 사용)
sudo certbot certonly --standalone -d <YOUR_DOMAIN> -m <ADMIN_EMAIL> --agree-tos --non-interactive
```

호스트 인증서를 Nginx 컨테이너에 읽기 전용으로 마운트하기 위해 서버 전용 `docker-compose.override.yml`(Git 미추적 권장)을 작성합니다.

```yaml
# /opt/corporate-card-settlement/docker-compose.override.yml
services:
  nginx:
    volumes:
      - /etc/letsencrypt/live/<YOUR_DOMAIN>/fullchain.pem:/etc/nginx/certs/server.crt:ro
      - /etc/letsencrypt/live/<YOUR_DOMAIN>/privkey.pem:/etc/nginx/certs/server.key:ro
```

`standalone` 방식 자동 갱신 시 포트 `80` 충돌을 방지하고, 단일 파일 심볼릭 링크 마운트에 새 인증서 inode가 반영되도록 `pre-hook`(Nginx 중지)과 `post-hook`(Nginx 컨테이너 재생성)을 등록합니다. Certbot은 갱신 실패 시에도 `post-hook`을 실행하므로 서비스 복구가 보장됩니다.
```bash
sudo tee /etc/letsencrypt/renewal-hooks/pre/stop-card-settlement-nginx.sh > /dev/null <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
cd /opt/corporate-card-settlement
docker compose -f docker-compose.yml -f docker-compose.prod.yml -f docker-compose.override.yml stop nginx
EOF

sudo tee /etc/letsencrypt/renewal-hooks/post/start-card-settlement-nginx.sh > /dev/null <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
cd /opt/corporate-card-settlement
docker compose -f docker-compose.yml -f docker-compose.prod.yml -f docker-compose.override.yml up -d --no-build --no-deps --force-recreate nginx
EOF

sudo chmod 755 /etc/letsencrypt/renewal-hooks/pre/stop-card-settlement-nginx.sh \
               /etc/letsencrypt/renewal-hooks/post/start-card-settlement-nginx.sh
sudo certbot renew --dry-run
```

### 4.7 환경변수(`.env`) 설정 및 초기 검증
```bash
cd /opt/corporate-card-settlement
sudo -u deploy cp .env.example .env
sudo -u deploy chmod 600 .env
```

`.env`에서 모든 `change_me_*` 값과 도메인을 운영 값으로 교체합니다.
- `NGINX_SERVER_NAME=<YOUR_DOMAIN>`
- `JWT_SECRET`: `openssl rand -base64 48`
- `ORACLE_PASSWORD`, `DB_OWNER_PASSWORD`, `DB_APP_PASSWORD`, `POSTGRES_SUPERUSER_PASSWORD`, `MOCK_*_DB_PASSWORD`, `SIM_BASIC_AUTH_PASSWORD`: 각각 `openssl rand -base64 24` (Oracle 비밀번호에는 따옴표 `"` 제외)

최초 배포 전 드라이런으로 설정을 검증합니다.
```bash
sudo -u deploy ./infra/scripts/deploy.sh --ref develop --dry-run
```

---

## 5. 프론트엔드 Docker 통합 구성

- **기술 스택**: React 19 + Vite 8 + TypeScript + Ant Design 6 (`engines.node >= 24`, 빌드 명령 `npm run build` → `frontend/dist`)
- **API / Nginx 계약**:
  - 메인 API: `frontend/src/api/client.ts`가 상대 경로 `baseURL: '/api'` 사용 → Nginx `/api/**` 프록시와 동일 출처로 연동
  - 시연 제어판 API: `frontend/src/api/sim.ts`가 `/sim/card/**`, `/sim/bank/**`, `/sim/erp/**` 경로 및 `v0.0.14` 필드(`server`, `mode`, `delayMillis`, `changedAt`, `cardCompanyCode`, `diffAmount`, `transferNo`) 사용
  - 제어판 요청(`simApi`)에 JWT를 붙이지 않으며 Nginx는 `auth_basic "Simulation Control"`로 3개 모의 서버 제어판 영역을 단일 Basic Auth로 통일
- **컨테이너 구성**:
  1. **`frontend/Dockerfile` / `.dockerignore` / `nginx.conf`**: `VITE_USE_MOCK=false npm run build` 실행 및 `mockServiceWorker.js` 제거, SPA 라우팅(`try_files $uri $uri/ /index.html;`) 및 `/healthz` 구성
  2. **Docker Compose & Nginx 게이트웨이**: `docker-compose.yml`에 `frontend` 서비스 포함, `docker-compose.prod.yml`에서 호스트 포트 비노출(`!reset []`), `infra/nginx/default.conf.template`의 `location /`을 `http://frontend:80`으로 프록시, `/sim/card|bank|erp/**`는 `proxy_set_header Authorization "";`로 Basic Auth 헤더 업스트림 유출 차단
  3. **`infra/scripts/deploy.sh` 연동**: `APP_IMAGES`(`${IMAGE_PREFIX}/frontend`), `APP_SERVICES`(`frontend`), `verify_healthchecks()`(`http://frontend:80/healthz` 및 SPA `/login` 200 검증) 및 `:rollback` 자동 롤백 대상 포함

---

## 6. Flyway 마이그레이션과 애플리케이션 롤백의 호환성 및 한계

`deploy.sh`의 자동 롤백은 **애플리케이션 컨테이너 이미지와 Git 커밋**만 직전 상태로 되돌리며, **DB 볼륨(`oracle_data`, `mock_postgres_data`)과 이미 적용된 Flyway 마이그레이션은 자동으로 되돌리지 않습니다.**

### 호환성 한계
1. **비하위호환(Destructive) 스키마 변경 시 롤백 실패**: 신규 마이그레이션에서 `DROP COLUMN`, `RENAME COLUMN`, 기본값 없는 `NOT NULL` 컬럼 추가, 제약조건 강화 등이 수행되면 직전 버전 애플리케이션이 구 스키마를 기대해 런타임 SQL 오류가 발생합니다.
2. **`db-migrate` 기반 Flyway 검증 및 롤백 구조 (PR #55 이후)**: `backend` 런타임(`application.yml`)은 `spring.flyway.enabled: false`이며, 배포·기동 시 일회성 `db-migrate` 컨테이너가 `CCS_OWNER`로 Flyway 마이그레이션을 실행한 뒤 정상 종료(`Exited 0`)해야 `backend`가 기동됩니다. 롤백 시에는 직전 커밋의 `db-migrate`(직전 `card-settlement/backend:rollback` 이미지)가 실행되므로, DB의 `flyway_schema_history`에 실패(`success=0`) 이력이나 체크섬 불일치·중간 마이그레이션 누락이 남아 있으면 `db-migrate` 단계에서 실패해 `backend`가 기동되지 않습니다.
3. **데이터 변환(Data Migration) 불가역성**: 마이그레이션 중 기존 행 데이터를 덮어쓴 경우 앱 롤백만으로 원복할 수 없습니다.

### 안전한 운영 배포 원칙 (Expand-and-Contract 패턴)
1. **배포 전 자동 DB 백업 확인**: `deploy.sh`는 서비스 업데이트 직전 `backup-db.sh`로 Oracle·PostgreSQL·행 수 매니페스트를 자동 백업하고 경로를 `${DEPLOY_STATE_DIR}/last_backup`에 기록합니다. Flyway 신규 마이그레이션이 포함된 배포에서는 이 백업 생성 여부를 반드시 확인합니다.
2. **하위 호환 우선(Expand)**: 신규 컬럼은 `NULL` 허용 또는 `DEFAULT` 값으로 추가하고, 기존 컬럼/테이블은 즉시 삭제하지 않습니다.
3. **2단계 정리(Contract)**: 구버전으로 롤백할 가능성이 사라진 다음 릴리스에서 사용하지 않는 컬럼/제약을 제거합니다.
4. **비하위호환 장애 시 복구**: 앱 자동 롤백 대신 ① 수정 마이그레이션(Forward-fix)을 배포하거나, ② 배포 직전 백업본으로 DB를 복구한 뒤 직전 버전 앱을 기동합니다.

---

## 7. 시연용 초기 계정 및 기본 비밀번호 외부 배포 보안 대책

`V5__insert_initial_data.sql`에는 시연용 20개 계정과 공통 초기 비밀번호(`password1234`의 BCrypt 해시)가 포함되어 있습니다. 외부 인터넷에 노출되는 서버에 그대로 배포할 경우 계정 탈취 위험이 있으므로 다음 대책을 적용합니다.

1. **시연/외부 공개 전 초기 비밀번호 교체**: 배포 직후 `admin`, `finance.lee`, `kim.manager` 등 주요 계정의 `password_hash`를 운영용 랜덤 BCrypt 해시로 교체합니다. (시연용 계정을 유지해야 하는 경우 발표 직전에만 활성화하고 종료 즉시 비활성화 또는 비밀번호 변경)
2. **네트워크 접근 제한(권장)**: 외부 공개 시연 서버라도 불특정 다수 접근이 불필요하다면 클라우드 보안 그룹 또는 Nginx `allow <팀/시연장 IP>; deny all;` IP 화이트리스트를 적용합니다.
3. **제어판(`/sim/**`) 이중 격리 유지**: `/sim/**`는 Nginx Basic Auth + `SIM_BASIC_AUTH_PASSWORD`(고강도 랜덤 값)로 보호하며, 시연 종료 후 즉시 비밀번호 회전 또는 접근 차단합니다.
4. **시연 종료 후 서버 정리**: 발표·평가 종료 후에는 인스턴스를 중지하거나 DB 볼륨의 시연 데이터를 초기화해 기본 비밀번호 계정이 상시 노출되지 않도록 관리합니다.

---

## 8. 운영 서버 배포 체크리스트

- [ ] **운영 서버 확보 및 초기 설정**: Ubuntu LTS(권장 4 vCPU / 16 GB RAM / 80 GB+ SSD), Docker `24.0+`, Compose `v2.24.4+`, `deploy` 계정, UFW(`22/80/443`), SSH 키 전용 로그인·Fail2ban
- [ ] **도메인 및 TLS 인증서 구성**: DNS A 레코드 연결, Certbot 발급, 서버 전용 `docker-compose.override.yml` 마운트 및 `pre`/`post` 자동 갱신 훅(`certbot renew --dry-run`)
- [ ] **운영 `.env` 설정 (`chmod 600`)**: `JWT_SECRET`, Oracle/PostgreSQL 비밀번호, `MOCK_*_DB_PASSWORD`, `SIM_BASIC_AUTH_PASSWORD`, `NGINX_SERVER_NAME` 교체 (`change_me_*` 0건 확인)
- [ ] **GitHub Environment 및 Secrets 등록**: `staging`/`production` 환경 생성(`production`은 Required reviewers 활성화), `DEPLOY_HOST`, `DEPLOY_USER`, `DEPLOY_SSH_KEY`, `DEPLOY_PATH`, 지문 검증을 마친 `DEPLOY_SSH_KNOWN_HOSTS`, Lightsail 방화벽용 최소 권한 AWS 키·Variables 등록
- [ ] **배포 드라이런 및 실배포**: GitHub Actions `deploy-cd`(`dry_run=true`) 확인 후 실배포 실행, 일회성 `db-migrate` 정상 종료(`Exited 0`), 앱 서버 4개(`backend`, `mock-card`, `mock-bank`, `mock-erp`) Actuator `UP` 및 나머지 서비스(`oracle-db`, `postgres-db`, `frontend`, `nginx`) 정상 상태·로그인·SPA 새로고침·제어판 Basic Auth 확인
- [ ] **초기 비밀번호 보안 조치 및 백업 스케줄 등록**: 시연 계정 비밀번호 교체/접근 제한 적용, Oracle/PostgreSQL 정기 백업 설정
