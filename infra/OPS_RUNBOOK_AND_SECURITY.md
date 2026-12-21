# 운영·Staging 서버 구축·배포 최종 런북 및 보안 체크리스트

이 문서는 **AWS Lightsail Staging 서버(`ap-southeast-2`, Ubuntu 24.04 LTS, x86-64, 4 vCPU, RAM 16GB, SSD 320GB)** 기준으로 8개 상시 컨테이너(`oracle-db`, `postgres-db`, `mock-card`, `mock-bank`, `mock-erp`, `backend`, `frontend`, `nginx`)와 일회성 `db-migrate` 컨테이너를 구축·배포·백업·운영하는 명령어와 보안 체크리스트를 정리합니다.

---

## 1. Staging 서버 사양 및 컨테이너 리소스 배치

| 항목 | Staging 서버 사양 | 비고 |
| --- | --- | --- |
| **클라우드 / 리전** | AWS Lightsail / 시드니 (`ap-southeast-2`) | 고정 IP(Static IP) 연결 |
| **OS / 아키텍처** | Ubuntu 24.04 LTS / `x86_64` (amd64) | `gvenzl/oracle-free:23-slim-faststart` 네이티브 실행 |
| **CPU / RAM / SSD** | 4 vCPU / 16GB RAM / 320GB SSD | 8개 컨테이너 동시 기동 및 Gradle/Vite 빌드 여유 확보 |
| **Swap** | 4GB (`/swapfile`) | 동시 Docker 이미지 빌드 시 메모리 스파이크(OOM) 방지 |

### 기동 대상 컨테이너 (상시 8개 + 일회성 1개)
1. `oracle-db` (메인 업무 DB, `FREEPDB1`)
2. `postgres-db` (모의 서버 공용 DB — `mock_card`, `mock_bank`, `mock_erp` DB·계정 분리)
3. `db-migrate` (**일회성 Flyway 마이그레이션**, `CCS_OWNER` 전용 — 성공 종료(`Exited 0`) 후 `backend` 기동)
4. `mock-card` (`8081`, 내부 전용)
5. `mock-bank` (`8082`, 내부 전용)
6. `mock-erp` (`8083`, 내부 전용)
7. `backend` (`8080`, 내부 전용, `CCS_APP` 전용 — `DB_OWNER_*` 미주입)
8. `frontend` (`80`, 내부 전용)
9. `nginx` (**유일한 외부 노출 포트 `80`, `443`**)

---

## 2. 서버 최초 구축부터 최초 배포까지 명령어

### 2-1. 시스템 기본 설정, Swap 및 Docker/Compose v2 설치 (`root` / `sudo`)
```bash
sudo apt-get update && sudo apt-get upgrade -y
sudo apt-get install -y ca-certificates curl gnupg git ufw fail2ban certbot

# 16GB RAM 서버에서도 8개 이미지 동시 빌드 시 OOM 방지를 위해 4GB Swap 구성 권장
sudo fallocate -l 4G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab

# Docker Engine 24.0+ & Docker Compose v2.24.4+ (!reset 지원 필수)
sudo install -m 0755 -d /etc/apt/keyrings
curl -fsSL https://download.docker.com/linux/ubuntu/gpg | sudo gpg --dearmor -o /etc/apt/keyrings/docker.gpg
sudo chmod a+r /etc/apt/keyrings/docker.gpg
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.gpg] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo "${VERSION_CODENAME}") stable" | sudo tee /etc/apt/sources.list.d/docker.list > /dev/null
sudo apt-get update && sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo systemctl enable --now docker
docker --version && docker compose version
```

### 2-2. 배포 전용 계정, 방화벽(Lightsail + UFW), SSH 보안 강화
- **AWS Lightsail 콘솔 Networking(방화벽)**: IPv4 인바운드 규칙에 TCP `22`(가능하면 관리자/CI IP 제한), `80`, `443`만 허용하고 나머지 포트(`1521`, `5432`, `8080~8083`, `3000`)는 차단합니다.
```bash
# 배포 전용 계정 생성 및 docker 그룹 추가
sudo adduser --disabled-password --gecos "" deploy
sudo usermod -aG docker deploy
sudo install -d -m 700 -o deploy -g deploy /home/deploy/.ssh
sudo tee /home/deploy/.ssh/authorized_keys > /dev/null <<'EOF'
<GitHub Actions 배포용 Ed25519 공개키>
EOF
sudo chown deploy:deploy /home/deploy/.ssh/authorized_keys && sudo chmod 600 /home/deploy/.ssh/authorized_keys

# OS 방화벽(UFW): 22, 80, 443만 허용
sudo ufw default deny incoming && sudo ufw default allow outgoing
sudo ufw allow 22/tcp && sudo ufw allow 80/tcp && sudo ufw allow 443/tcp
sudo ufw --force enable && sudo ufw status verbose

# SSH 키 전용 로그인 강제 & Fail2ban 활성화
sudo tee /etc/ssh/sshd_config.d/99-hardening.conf > /dev/null <<'EOF'
PermitRootLogin no
PasswordAuthentication no
KbdInteractiveAuthentication no
PubkeyAuthentication yes
MaxAuthTries 4
EOF
sudo sshd -t && sudo systemctl reload ssh
sudo systemctl enable --now fail2ban

# GitHub Secret DEPLOY_SSH_KNOWN_HOSTS 등록 전 서버 호스트 키 지문 확인
ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub -E sha256
```

### 2-3. HTTPS 인증서(Certbot), 저장소 클론 및 `.env` 설정 (ERP 변수 포함)
```bash
# 도메인 DNS A 레코드(Lightsail Static IP) 연결 후 인증서 발급
sudo certbot certonly --standalone -d <YOUR_DOMAIN> -m <ADMIN_EMAIL> --agree-tos --non-interactive

# 저장소 클론 및 .env 생성
sudo install -d -o deploy -g deploy /opt/corporate-card-settlement
sudo -u deploy git clone https://github.com/card-settlement-team/corporate-card-settlement.git /opt/corporate-card-settlement
cd /opt/corporate-card-settlement
sudo -u deploy git checkout develop
sudo -u deploy cp .env.example .env && sudo -u deploy chmod 600 .env

# JWT_SECRET(48바이트 Base64) 및 랜덤 비밀번호 생성 예시
openssl rand -base64 48
```

`.env`에서 반드시 운영 전용 값으로 교체해야 하는 항목(ERP 포함):
| 분류 | 필수 환경변수 | 비고 |
| --- | --- | --- |
| 인증 / JWT | `JWT_SECRET` | 48바이트 이상 랜덤 문자열 |
| Oracle DB | `ORACLE_PASSWORD`, `DB_OWNER_PASSWORD`, `DB_APP_PASSWORD` | `change_me_*` 잔존 금지 |
| PostgreSQL | `POSTGRES_SUPERUSER_PASSWORD` | 모의 서버 3개 공용 슈퍼유저 |
| 모의 카드사 | `MOCK_CARD_DB=mock_card`, `MOCK_CARD_DB_USER=mock_card`, `MOCK_CARD_DB_PASSWORD` | 전용 계정 분리 |
| 모의 은행 | `MOCK_BANK_DB=mock_bank`, `MOCK_BANK_DB_USER=mock_bank`, `MOCK_BANK_DB_PASSWORD` | 전용 계정 분리 |
| **모의 ERP** | `MOCK_ERP_PORT=8083`, `MOCK_ERP_DB=mock_erp`, `MOCK_ERP_DB_USER=mock_erp`, `MOCK_ERP_DB_PASSWORD` | 컨테이너 내부 `MOCK_ERP_URL=http://mock-erp:8083`은 `docker-compose.yml`에서 자동 연결 |
| Nginx / 제어판 | `NGINX_SERVER_NAME=<YOUR_DOMAIN>`, `SIM_BASIC_AUTH_USER`, `SIM_BASIC_AUTH_PASSWORD` | `/sim/**` Basic Auth 자격 증명 |

```bash
# 운영 TLS 인증서 마운트 (서버 전용, Git 미추적)
sudo -u deploy tee /opt/corporate-card-settlement/docker-compose.override.yml > /dev/null <<'EOF'
services:
  nginx:
    volumes:
      - /etc/letsencrypt/live/<YOUR_DOMAIN>/fullchain.pem:/etc/nginx/certs/server.crt:ro
      - /etc/letsencrypt/live/<YOUR_DOMAIN>/privkey.pem:/etc/nginx/certs/server.key:ro
EOF

# Certbot standalone 자동 갱신용 pre/post hook (갱신 전 nginx 중지 -> 갱신 후 nginx 컨테이너 재생성)
# ※ 갱신 실패 시에도 post-hook이 실행되어 nginx 복구를 보장하며, 단일 파일 symlink 마운트에 새 인증서 inode가 반영됨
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

### 2-4. 최초 배포, 헬스체크 진단 및 정기 DB 백업 등록
```bash
cd /opt/corporate-card-settlement

# 1. 드라이런 사전 점검
sudo -u deploy ./infra/scripts/deploy.sh --ref develop --dry-run

# 2. 최초 배포 실행 (8개 컨테이너 빌드·기동·헬스체크)
sudo -u deploy ./infra/scripts/deploy.sh --ref develop --health-timeout 240

# 3. 전체 8개 서비스 헬스체크 및 장애 진단
sudo -u deploy ./infra/scripts/healthcheck-diagnose.sh --verbose

# 4. 정기 백업 디렉터리 준비 및 매일 새벽 03:00 cron 등록 (보관 7일)
#    backup-db.sh는 pg_dumpall을 사용하므로 mock_card, mock_bank, mock_erp DB를 모두 포함해 백업한다.
sudo install -d -m 700 -o deploy -g deploy /var/backups/card-settlement
(sudo -u deploy crontab -l 2>/dev/null; echo '0 3 * * * /opt/corporate-card-settlement/infra/scripts/backup-db.sh --backup-dir /var/backups/card-settlement --retention-days 7 >> /var/log/card-settlement-backup.log 2>&1') | sudo -u deploy crontab -
```

### 2-5. 빌드 시 메모리 부족(OOM) 대응 방안
- **1차 예방**: 2-1절의 4GB Swap 활성화 + `docker builder prune -f` 주기적 정리
- **2차 대응 (순차 빌드)**: 6개 앱 이미지를 동시에 빌드할 때 부하가 집중되면 아래처럼 모의 서버와 백엔드·프론트를 나누어 빌드한 뒤 `deploy.sh`를 실행합니다.
  ```bash
  export DOCKER_BUILDKIT=1
  export COMPOSE_PARALLEL_LIMIT=2
  docker compose -f docker-compose.yml -f docker-compose.prod.yml build mock-card mock-bank mock-erp
  docker compose -f docker-compose.yml -f docker-compose.prod.yml build backend frontend nginx
  sudo -u deploy ./infra/scripts/deploy.sh --ref develop --health-timeout 240
  ```

---

## 3. GitHub Environment · Secrets 설정 및 `deploy-cd` 실행 명령어

### 3-1. GitHub Environment 및 Secrets 목록 (`.github/workflows/deploy.yml` 기준)
- **GitHub Environments**: `staging` (발표/통합 검증용), `production` (운영용 — **Required reviewers** 수동 승인 활성화 권장)
- 각 Environment에 등록할 **Secrets**:
  | Secret 이름 | 필수 | 예시 / 설명 |
  | --- | :---: | --- |
  | `DEPLOY_HOST` | 필수 | Lightsail Static IP 또는 도메인 |
  | `DEPLOY_PORT` | 선택 | SSH 포트 (미설정 시 `22`) |
  | `DEPLOY_USER` | 필수 | `deploy` |
  | `DEPLOY_SSH_KEY` | 필수 | `deploy` 계정 접속용 Ed25519 개인키 전문 |
  | `DEPLOY_PATH` | 필수 | `/opt/corporate-card-settlement` (`..` 없는 절대 경로) |
  | `DEPLOY_SSH_KNOWN_HOSTS` | 필수 | `ssh-keyscan -p 22 -t ed25519 <HOST>` 결과 (사전에 `ssh-keygen -lf` 지문 대조 필수) |
  | `AWS_LIGHTSAIL_ACCESS_KEY_ID` | 선택 | Lightsail 임시 SSH 방화벽 개방·정리용 최소 권한 IAM 액세스 키 ID |
  | `AWS_LIGHTSAIL_SECRET_ACCESS_KEY` | 선택 | 위 최소 권한 IAM 사용자의 시크릿 액세스 키 |
- **Environment Variables** (Lightsail 임시 방화벽 사용 시): `AWS_DEPLOY_REGION`, `LIGHTSAIL_INSTANCE_NAME`

### 3-2. `deploy-cd` 수동 실행 명령어 (`gh` CLI)
```bash
# 1) 드라이런 검증 (기본 dry_run=true)
gh workflow run deploy.yml --ref develop \
  -f environment=staging \
  -f target_ref=develop \
  -f dry_run=true \
  -f health_timeout=240

# 2) 실제 Staging 배포 실행 (8개 컨테이너 업데이트 + 실패 시 6개 앱 이미지 자동 롤백)
gh workflow run deploy.yml --ref develop \
  -f environment=staging \
  -f target_ref=develop \
  -f dry_run=false \
  -f health_timeout=240
```

### 3-3. ERP DB 백업·복구 및 `db-migrate` 재기동 동작 확인
- **`infra/scripts/backup-db.sh`**: `pg_dumpall --clean --if-exists`로 실행되므로 **`mock_card`, `mock_bank`, `mock_erp` 3개 DB와 전용 계정이 모두 포함**됩니다. 백업 시작 전 실행 중인 쓰기 서비스(`backend`, `mock-card`, `mock-bank`, `mock-erp`)를 일시 중지해 두 DB 시점을 맞추고, 테이블별 행 수 `manifest_*.txt`를 함께 생성합니다. 백업 완료 후에는 기존 실행 중이던 서비스만 `up -d --no-build --no-deps`로 복원하며, `backend` 재기동 전 `db-migrate`(`--exit-code-from db-migrate`)를 선행 실행합니다.
- **`infra/scripts/restore-db.sh`**: 복구 전 `backend`와 `mock-card`, `mock-bank`, `mock-erp` 3개 모의 서버를 모두 중지한 뒤 복구하며, `psql` 로그의 예상 외 `ERROR:` 검출 및 `flyway_schema_history`·매니페스트 행 수 대조 검증을 수행한 뒤 `db-migrate` 성공 확인 후 기존 실행 서비스만 재기동합니다.

### 3-4. 배포 실패 시 DB 복구 판단
Oracle은 DDL(`CREATE`/`ALTER`)이 실행 즉시 자동 커밋되므로, Flyway 마이그레이션이 중간에 실패하면 **앱 이미지 롤백과 DB 상태 복구는 별개**로 판단해야 합니다. (`deploy.sh`는 실패 시 앱 이미지만 직전 `:rollback` 스냅샷으로 되돌리고 `${DEPLOY_STATE_DIR}/last_backup` 경로를 경고로 출력합니다.)

1. **실패한 Flyway 마이그레이션 존재 여부 확인**:
   ```bash
   docker compose -f docker-compose.yml -f docker-compose.prod.yml exec -T oracle-db \
     sqlplus -s / as sysdba <<'SQL'
   ALTER SESSION SET CONTAINER = FREEPDB1;
   SELECT "installed_rank", "version", "description", "success"
     FROM CCS_OWNER."flyway_schema_history"
    WHERE "success" = 0;
   EXIT;
   SQL
   ```
2. **복구 여부 결정**:
   - `success = 0` 행이 **없으면**: 스키마가 변경되지 않았거나 정상 적용 상태이므로 앱 롤백만으로 충분합니다.
   - `success = 0` 행이 **1건 이상 있으면**: 반쯤 적용된 DDL이 남아 있으므로 `${DEPLOY_STATE_DIR}/last_backup`에 기록된 직전 백업으로 즉시 DB를 복구합니다.
     ```bash
     cat /var/tmp/card-settlement-deploy/last_backup
     ./infra/scripts/restore-db.sh --confirm \
       --postgres-backup <POSTGRES_BACKUP> \
       --oracle-backup   <ORACLE_BACKUP> \
       --manifest        <MANIFEST>
     ```
3. **기존 Staging HTTPS 인증서 및 시연 계정 비밀번호 유지 확인**:
   - 일반 `deploy.sh` 배포에서는 서버 전용 `docker-compose.override.yml`(Let's Encrypt 인증서 마운트)과 DB 볼륨을 유지하므로 **HTTPS 인증서와 변경된 시연 계정 비밀번호가 그대로 유지**됩니다.
   - `restore-db.sh` 복구 시에도 `docker-compose.override.yml`은 영향받지 않으므로 HTTPS 인증서는 유지되며, DB는 백업 시점 상태로 돌아가므로 **시연 계정 비밀번호를 변경한 이후에 생성된 백업**으로 복구해야 변경된 비밀번호가 유지됩니다.

---

## 4. 시연 초기 계정 보안 및 접근 제한 방안

`V5__insert_initial_data.sql`에는 발표 시연용 초기 계정(`admin`, `kim.employee`, `kim.manager`, `finance.lee`, `finance.park`, 공통 비밀번호 `password1234`)이 포함되어 있습니다. 외부 공개 서버(Staging/Production)에 배포할 때는 아래 중 최소 하나 이상을 반드시 적용합니다.
1. **네트워크 접근 제한 (발표 전 가장 권장)**: Lightsail 방화벽 또는 Nginx `allow`/`deny` 지시어로 팀원·발표장 공인 IP만 `443` 접근 허용
2. **비밀번호 교체**: 외부 상시 공개 시 시연 계정 비밀번호를 강력한 비밀번호로 변경하거나 테스트 완료 후 서버 중지
3. **제어판 이중 보호**: `/sim/**` 경로는 Nginx Basic Auth 필수 유지 및 `SIM_BASIC_AUTH_PASSWORD` 랜덤 24자 이상 설정

---

## 5. 실제 배포 환경 보안 체크리스트

### 네트워크 및 방화벽
- [ ] Lightsail 방화벽 및 UFW에서 인바운드 TCP `22`(관리자/CI IP 제한 권장), `80`, `443`만 허용
- [ ] `docker compose -f docker-compose.yml -f docker-compose.prod.yml config`에서 `nginx` `80/443` 외 호스트 포트 노출 0건 확인
- [ ] 외부에서 `/actuator/**`, `/mock-card/**`, `/mock-bank/**`, `/mock-erp/**`, `/transactions`, `/bills`, `/transfers`, `/journals` 접근 시 `403` 차단 확인

### SSH 및 GitHub Actions CD 보안
- [ ] `PermitRootLogin no`, `PasswordAuthentication no`, Ed25519 키 전용 로그인 및 `fail2ban` 활성화
- [ ] `DEPLOY_SSH_KNOWN_HOSTS` 등록 전 Lightsail 콘솔에서 `ssh-keygen -lf` 지문 일치 검증
- [ ] GitHub Environment(`production`)에 **Required reviewers** 수동 승인 규칙 활성화
- [ ] `deploy-cd` 기본값 `dry_run=true` 유지
- [ ] CD 전용 IAM 사용자(`ccs-cd-lightsail-fw`)는 `lightsail:GetInstancePortStates`, `lightsail:PutInstancePublicPorts` 2개 권한만 유지
- [ ] **서버 운영을 끝낼 때 운영 정리**: CD 전용 IAM 사용자(`ccs-cd-lightsail-fw`)의 AWS 액세스 키 삭제(또는 비활성화) 및 GitHub Environment의 `AWS_LIGHTSAIL_ACCESS_KEY_ID`·`AWS_LIGHTSAIL_SECRET_ACCESS_KEY` 삭제

### TLS, 인증 및 데이터 보호
- [ ] `.env` 권한 `600`, Git 미추적, `change_me_*` 플레이스홀더 0건 확인 (`MOCK_ERP_DB_PASSWORD` 포함)
- [ ] Let's Encrypt 인증서 유효 기간 및 `certbot renew --dry-run` 자동 갱신 확인
- [ ] `/sim/**` 제어판 Basic Auth 미인증 `401`·JWT 단독 `401` 차단 및 `proxy_set_header Authorization ""` 업스트림 헤더 제거 확인
- [ ] `docker compose down -v` 및 `docker volume prune` 금지 정책 팀 공유
- [ ] `backup-db.sh` 정기 백업(`mock_erp` 포함) 및 `restore-db.sh --confirm` 복구 리허설 확인

---

## 6. `develop → main` 릴리스 PR 생성 및 병합 절차

> **주의**: 모든 필수 CI 통과 및 E2E 검증이 끝난 뒤 실행합니다.

1. **사전 점검**:
   ```bash
   git fetch origin --prune
   gh pr list --state open   # 미병합 PR 0건 확인
   gh run list --branch develop --limit 10   # backend-ci, frontend-ci, mock-card-ci, mock-bank-ci, mock-erp-ci 전체 통과 확인
   ```
2. **릴리스 PR 생성 (`develop → main`)**:
   ```bash
   gh pr create \
     --base main \
     --head develop \
     --title "release: 법인카드 정산 시스템 v1.0.0" \
     --body "v0.0.14 명세 기준 전체 업무(결의·결재·예산·월마감·대사·이체 2인승인·ERP 아웃박스·감사/잠금) 및 8개 상시 컨테이너·db-migrate 운영 인프라 통합 릴리스"
   ```
3. **최종 병합 및 태그 부여**:
   - 필수 CI 전체 통과 및 팀원 리뷰 승인 확인 후 `gh pr merge <PR_NUM> --merge` (브랜치 보호 우회 금지, `develop` 브랜치 삭제 금지)
   - 필요 시 `main`에 릴리스 태그(`v1.0.0`) 생성 후 Staging/운영 서버에서 `--ref v1.0.0` 또는 `--ref main`으로 배포 검증
