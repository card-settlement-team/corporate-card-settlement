# 운영 서버 구축·배포 최종 명령어 및 보안 체크리스트

이 문서는 Ubuntu 22.04/24.04 LTS 운영 서버를 처음 확보한 시점부터 최초 배포, 정기 백업, 장애 진단, GitHub Actions CD 연동까지 실행하는 최종 명령어와 운영 보안 체크리스트를 정리합니다.

---

## 1. 서버 최초 구축부터 배포까지 최종 명령어

### 1단계 — 시스템 기본 설정, Swap 및 Docker/Compose v2 설치 (root / sudo)
```bash
sudo apt-get update && sudo apt-get upgrade -y
sudo apt-get install -y ca-certificates curl gnupg git ufw fail2ban certbot

# 8GB RAM 서버일 경우 4GB Swap 구성 (16GB 이상은 선택)
sudo fallocate -l 4G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab

# Docker Engine 24.0+ & Docker Compose v2.24.4+
sudo install -m 0755 -d /etc/apt/keyrings
curl -fsSL https://download.docker.com/linux/ubuntu/gpg | sudo gpg --dearmor -o /etc/apt/keyrings/docker.gpg
sudo chmod a+r /etc/apt/keyrings/docker.gpg
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.gpg] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo "${VERSION_CODENAME}") stable" | sudo tee /etc/apt/sources.list.d/docker.list > /dev/null
sudo apt-get update && sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo systemctl enable --now docker
docker --version && docker compose version
```

### 2단계 — 배포 전용 계정, 방화벽(UFW), SSH 보안 강화
```bash
# 배포 전용 계정 생성 및 docker 그룹 추가
sudo adduser --disabled-password --gecos "" deploy
sudo usermod -aG docker deploy
sudo install -d -m 700 -o deploy -g deploy /home/deploy/.ssh
sudo tee /home/deploy/.ssh/authorized_keys > /dev/null <<'EOF'
<GitHub Actions 배포용 Ed25519 공개키>
EOF
sudo chown deploy:deploy /home/deploy/.ssh/authorized_keys && sudo chmod 600 /home/deploy/.ssh/authorized_keys

# 방화벽: 22, 80, 443만 허용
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

# GitHub Secret DEPLOY_SSH_KNOWN_HOSTS 등록 전 서버 지문 확인
ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub -E sha256
```

### 3단계 — HTTPS 인증서(Certbot), 저장소 클론 및 `.env` 설정
```bash
# 도메인 DNS A 레코드 연결 후 인증서 발급
sudo certbot certonly --standalone -d <YOUR_DOMAIN> -m <ADMIN_EMAIL> --agree-tos --non-interactive

# 저장소 클론 및 .env 생성
sudo install -d -o deploy -g deploy /opt/corporate-card-settlement
sudo -u deploy git clone https://github.com/card-settlement-team/corporate-card-settlement.git /opt/corporate-card-settlement
cd /opt/corporate-card-settlement
sudo -u deploy git checkout develop
sudo -u deploy cp .env.example .env && sudo -u deploy chmod 600 .env
# 이후 .env의 모든 change_me_* 값 및 NGINX_SERVER_NAME=<YOUR_DOMAIN> 편집

# 운영 TLS 인증서 마운트 (서버 전용, Git 미추적)
sudo -u deploy tee /opt/corporate-card-settlement/docker-compose.override.yml > /dev/null <<'EOF'
services:
  nginx:
    volumes:
      - /etc/letsencrypt/live/<YOUR_DOMAIN>/fullchain.pem:/etc/nginx/certs/server.crt:ro
      - /etc/letsencrypt/live/<YOUR_DOMAIN>/privkey.pem:/etc/nginx/certs/server.key:ro
EOF

# Certbot 자동 갱신 시 Nginx 무중단 리로드 훅
sudo tee /etc/letsencrypt/renewal-hooks/deploy/reload-card-settlement-nginx.sh > /dev/null <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
cd /opt/corporate-card-settlement
docker compose -f docker-compose.yml -f docker-compose.prod.yml -f docker-compose.override.yml exec -T nginx nginx -t
docker compose -f docker-compose.yml -f docker-compose.prod.yml -f docker-compose.override.yml exec -T nginx nginx -s reload
EOF
sudo chmod +x /etc/letsencrypt/renewal-hooks/deploy/reload-card-settlement-nginx.sh
sudo certbot renew --dry-run
```

### 4단계 — 최초 배포, 헬스체크 진단 및 정기 DB 백업 등록
```bash
cd /opt/corporate-card-settlement

# 1. 드라이런 사전 점검
sudo -u deploy ./infra/scripts/deploy.sh --ref develop --dry-run

# 2. 최초 배포 실행 (7개 컨테이너 빌드·기동·헬스체크)
sudo -u deploy ./infra/scripts/deploy.sh --ref develop --health-timeout 240

# 3. 전체 서비스 헬스체크 및 장애 진단
sudo -u deploy ./infra/scripts/healthcheck-diagnose.sh --verbose

# 4. 정기 백업 디렉터리 준비 및 매일 새벽 03:00 cron 등록 (보관 7일)
sudo install -d -m 700 -o deploy -g deploy /var/backups/card-settlement
(sudo -u deploy crontab -l 2>/dev/null; echo '0 3 * * * /opt/corporate-card-settlement/infra/scripts/backup-db.sh --backup-dir /var/backups/card-settlement --retention-days 7 >> /var/log/card-settlement-backup.log 2>&1') | sudo -u deploy crontab -
```

---

## 2. 기존 CD 워크플로(`.github/workflows/deploy.yml`) 연동 확인

| 운영 도구 | CD 연동 방식 | 비고 |
| --- | --- | --- |
| `infra/scripts/deploy.sh` | `deploy.yml`에서 SSH `bash -s --`로 직접 호출 | 배포·헬스체크·실패 시 자동 롤백 내장 |
| `infra/scripts/backup-db.sh` | Flyway 신규 마이그레이션 포함 배포 직전 서버에서 수동/사전 실행 권장 | `deploy.yml`에 강제 결합하지 않아 빠른 배포 유지 |
| `infra/scripts/healthcheck-diagnose.sh` | 배포 후 수동 진단, cron 모니터링 또는 `deploy.yml` 후속 step으로 바로 호출 가능 (`exit 0/1`) | 장애 시 실패 서비스 로그 자동 출력 |
| `.github/workflows/frontend-ci.yml` | `frontend/**` 변경 PR/push 시 자동 실행 (`oxlint`, `tsc`, `VITE_USE_MOCK=false` 빌드, Docker 이미지 MSW 미포함 검증) | 기존 `backend-ci`, `mock-*-ci`와 경로 충돌 없음 |

---

## 3. 실제 배포 환경 보안 체크리스트

### 네트워크 및 방화벽
- [ ] 클라우드 보안 그룹 및 UFW에서 인바운드 TCP `22`(가능하면 관리자/CI IP 제한), `80`, `443`만 허용
- [ ] `docker compose -f docker-compose.yml -f docker-compose.prod.yml config`에서 `nginx` `80/443` 외 호스트 포트 노출 0건 확인
- [ ] 외부에서 `/actuator/**`, `/mock-card/**`, `/mock-bank/**`, `/transactions`, `/bills`, `/transfers` 접근 시 `403` 차단 확인

### SSH 및 GitHub Actions CD 보안
- [ ] `PermitRootLogin no`, `PasswordAuthentication no`, Ed25519 키 전용 로그인 및 `fail2ban` 활성화
- [ ] `DEPLOY_SSH_KNOWN_HOSTS` 등록 전 클라우드 콘솔 등 신뢰 경로에서 `ssh-keygen -lf` 지문 일치 검증
- [ ] GitHub Environment(`production`)에 **Required reviewers** 수동 승인 규칙 활성화
- [ ] `deploy-cd` 워크플로 기본값 `dry_run=true` 유지 및 자동 배포 전환 시 팀 합의 후 적용

### TLS, 인증 및 비밀값 관리
- [ ] `.env` 권한 `600`, Git 미추적 확인, `change_me_*` 플레이스홀더 0건 확인
- [ ] `JWT_SECRET`(48바이트 랜덤), DB 비밀번호, `SIM_BASIC_AUTH_PASSWORD` 모두 운영 전용 랜덤 값으로 교체
- [ ] Let's Encrypt 인증서 유효 기간 및 `certbot renew --dry-run` 자동 갱신 확인
- [ ] `/sim/**` 제어판 Basic Auth 미인증 `401`·JWT 단독 `401` 차단 및 `proxy_set_header Authorization ""` 업스트림 헤더 제거 확인

### 시연 초기 계정 및 데이터 보호
- [ ] 외부 공개 배포 시 `V5__insert_initial_data.sql` 초기 계정(`password1234`)의 비밀번호 교체 또는 IP 화이트리스트 적용
- [ ] `docker compose down -v` 및 `docker volume prune` 금지 정책 팀 공유
- [ ] `backup-db.sh` 정기 스케줄 동작 및 `restore-db.sh --confirm` 복구 리허설 확인
