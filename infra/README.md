# 법인카드 정산 시스템 인프라 및 배포 가이드

Oracle 메인 DB, PostgreSQL 모의 서버 DB, 메인 백엔드(`backend`), 모의 카드사(`mock-card`), 모의 은행(`mock-bank`), Nginx HTTPS 리버스 프록시를 Docker Compose로 통합 실행·배포하기 위한 운영 가이드입니다.

> **CD 자동 배포 및 Ubuntu 운영 서버 초기 설정 가이드**: [infra/DEPLOYMENT_CD.md](./DEPLOYMENT_CD.md) 참고 (`deploy.sh`, GitHub Actions `deploy-cd`, 서버 사양 산정, GitHub Secrets, UFW/SSH/Certbot 설정)

---

## 1. 최초 서버 환경 설정 및 요구 버전
- **OS**: Linux (`amd64` / `arm64`), macOS (Apple Silicon / Intel), Windows (WSL2 + Docker Desktop)
- **Docker Engine**: `24.0+`
- **Docker Compose**: **`v2.24.4+`** (`docker-compose.prod.yml`의 `!reset`, `!override` 문법 지원 필수; 검증 환경 `v5.3.1`)
- **로컬 빌드용 JDK (선택)**: Java 17 (`backend`, `mock-*` Gradle 8.14.3 빌드 시 사용)
- **방화벽 (운영 서버)**: 인바운드 TCP `80`, `443`만 허용 (`1521`, `5432`, `8080`, `8081`, `8082` 외부 차단)

버전 확인:
```bash
docker --version
docker compose version
```

---

## 2. 환경변수 설정 및 `JWT_SECRET` 생성

1. 템플릿을 복사해 `.env` 파일을 생성합니다 (`.env`는 `.gitignore`로 Git 추적 제외).
   ```bash
   cp .env.example .env
   chmod 600 .env
   ```
2. 강력한 `JWT_SECRET` 및 비밀번호를 생성해 `.env`의 모든 `change_me_*` 값을 교체합니다.
   ```bash
   # JWT_SECRET 생성 (최소 32바이트 이상 랜덤 문자열)
   openssl rand -base64 48

   # DB / Basic Auth 비밀번호 생성 예시
   openssl rand -base64 24
   ```
3. 필수 설정 변수:
   - `JWT_SECRET`: 메인 백엔드 JWT 서명 키
   - `ORACLE_PASSWORD`, `DB_OWNER_PASSWORD`, `DB_APP_PASSWORD`: Oracle 시스템 및 `CCS_OWNER`/`CCS_APP` 비밀번호
   - `POSTGRES_SUPERUSER_PASSWORD`, `MOCK_CARD_DB_PASSWORD`, `MOCK_BANK_DB_PASSWORD`, `MOCK_ERP_DB_PASSWORD`: PostgreSQL 슈퍼유저 및 기관별 DB 비밀번호
   - `SIM_BASIC_AUTH_USER`, `SIM_BASIC_AUTH_PASSWORD`: Nginx `/sim/**` 제어판 Basic Auth 계정 (컨테이너 기동 시 `.htpasswd`로 동적 생성되며 이미지/로그에 남지 않음)

---

## 3. HTTPS 인증서 설정 및 갱신

- **로컬 개발**: `/etc/nginx/certs/server.crt`, `server.key`가 마운트되지 않으면 `infra/nginx/entrypoint.sh`가 컨테이너 기동 시 자체 서명 인증서를 자동 생성합니다.
- **운영 배포**: 도메인용 TLS 인증서(Let's Encrypt 등)를 호스트에 배치하고 Nginx 서비스에 읽기 전용 볼륨으로 마운트합니다.
  ```yaml
  # docker-compose.override.yml 등 운영 마운트 예시
  services:
    nginx:
      volumes:
        - /etc/letsencrypt/live/<DOMAIN>/fullchain.pem:/etc/nginx/certs/server.crt:ro
        - /etc/letsencrypt/live/<DOMAIN>/privkey.pem:/etc/nginx/certs/server.key:ro
  ```
- **무중단 인증서 갱신**:
  ```bash
  sudo certbot renew --quiet
  docker compose -f docker-compose.yml -f docker-compose.prod.yml exec nginx nginx -t
  docker compose -f docker-compose.yml -f docker-compose.prod.yml exec nginx nginx -s reload
  ```

---

## 4. 실행 명령어 (로컬 vs 배포)

### 로컬 개발 환경 (모든 포트 `127.0.0.1` 전용 바인딩)
```bash
# 설정 검증
docker compose config

# 전체 빌드 및 기동
docker compose up -d --build --wait
```
- 로컬 기본 바인딩: Oracle `127.0.0.1:1521`, PostgreSQL `127.0.0.1:5432`, Backend `127.0.0.1:8080`, Mock Card `127.0.0.1:8081`, Mock Bank `127.0.0.1:8082`, Nginx HTTP `127.0.0.1:18080` → HTTPS `127.0.0.1:18443`

### 배포 환경 (`nginx` `80`/`443`만 외부 노출)
```bash
# 배포 포트 노출 검증 (nginx 80, 443 외 포트 0개 확인)
docker compose -f docker-compose.yml -f docker-compose.prod.yml config

# 전체 빌드 및 기동
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build --wait
```

---

## 5. 컨테이너 상태·로그 확인 및 보안 경로 정책

```bash
# 상태 및 헬스체크 확인
docker compose ps

# 서비스별 실시간 로그 확인
docker compose logs -f backend
docker compose logs -f mock-card mock-bank nginx
```

### Nginx 라우팅 및 보안 요약
- **HTTP → HTTPS**: `80` 요청은 모두 `301` HTTPS 리다이렉트 (로컬은 `NGINX_HTTPS_PORT` 포트 포함, 배포 `443`은 포트 생략)
- **`/api/**`**: `http://backend:8080` (Docker 내부 DNS)
- **`/sim/card/**`**: Basic Auth 필수 → `http://mock-card:8081/sim/**`
- **`/sim/bank/**`**: Basic Auth 필수 → `http://mock-bank:8082/sim/**`
- **`/sim/erp/**`**: Basic Auth 필수 → `http://mock-erp:8083/sim/**` (`IF-SIM-001` 모드 제어, `IF-SIM-005` 수신 전표 조회)
- **외부 차단 (`403`)**: `/actuator/**`, `/mock-card/**`, `/mock-bank/**`, `/mock-erp/**`, `/transactions`, `/bills`, `/transfers`, `/journals`

---

## 6. 장애 발생 시 대응

1. **초기화 스크립트 실패**: `docker compose logs oracle-db postgres-db`로 원인(환경변수 누락, Oracle 비밀번호 내 `"` 포함 등) 확인 후 수정. 초기 빈 볼륨 상태에 한해 해당 서비스 볼륨만 재생성.
2. **로컬 포트 충돌 (`address already in use`)**: `.env`의 `ORACLE_PORT`, `POSTGRES_PORT`, `NGINX_HTTP_PORT`, `NGINX_HTTPS_PORT`를 비어 있는 포트로 변경.
3. **DB 마이그레이션 실패**: `db-migrate`가 실패하면 `backend`가 뜨지 않음. `oracle-db`가 `healthy`인지 및 `DB_OWNER_USER`/`DB_OWNER_PASSWORD` 일치 여부 확인 (`docker compose logs db-migrate`).
4. **Nginx 설정 오류**: `docker compose exec nginx nginx -t`로 문법 검증.

---

## 7. 데이터 유지, 백업, 재시작, 업데이트 및 롤백

### 데이터 유지 및 백업
- 데이터는 Named Volume(`oracle_data`, `mock_postgres_data`)에 영속 저장됩니다.
- **절대 `docker compose down -v`를 운영/데이터 보유 환경에서 실행하지 마세요.**
```bash
# PostgreSQL 모의 DB 전체 논리 백업
docker compose exec -T postgres-db sh -c 'pg_dumpall -U "$POSTGRES_USER"' > backup_mock_pg_$(date +%Y%m%d_%H%M%S).sql

# Oracle FREEPDB1 볼륨 스냅샷(컨테이너 정지 후 tar 백업 예시)
docker compose stop oracle-db
docker run --rm -v corporate-card-settlement_oracle_data:/data -v "$(pwd)":/backup alpine \
  tar czf /backup/oracle_data_$(date +%Y%m%d_%H%M%S).tar.gz -C /data .
docker compose start oracle-db
```

### 서비스 재시작
```bash
# 개별 서비스 재시작 (데이터 유지)
docker compose restart backend
docker compose restart mock-card mock-bank

# 컨테이너만 내리기 (볼륨 유지)
docker compose down
```

### 업데이트 및 롤백
```bash
# 1. 업데이트 (특정 서비스만 무중단 재빌드/교체)
git pull origin develop
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build --no-deps backend

# 2. 롤백 (직전 정상 커밋으로 복귀 후 재빌드)
git checkout <PREVIOUS_GOOD_COMMIT>
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build --no-deps backend
```

---

## 8. 발표 시연용 API 호출 예시

*(로컬 자체 서명 인증서 기준 `-k` 옵션 사용, 운영 인증서에서는 `-k` 제거)*

```bash
export SIM_URL="https://127.0.0.1:18443"
export SIM_AUTH="<SIM_BASIC_AUTH_USER>:<SIM_BASIC_AUTH_PASSWORD>"

# 1. 카드 목록 조회 (IF-SIM-003)
curl -ksS -u "$SIM_AUTH" "$SIM_URL/sim/card/cards?cardCompanyCode=C01"

# 2. 카드 승인 거래 발생 (IF-SIM-002)
curl -ksS -u "$SIM_AUTH" -X POST "$SIM_URL/sim/card/transactions" \
  -H "Content-Type: application/json" \
  -d '{"transactionType":"APPROVAL","cardCompanyCode":"C01","cardRefNo":"C01-0000000001","totalAmount":55000,"merchantName":"시연가맹점"}'

# 3. 백엔드 카드 내역 즉시 수신 (Nginx /api/** 경유)
curl -ksS -X POST "$SIM_URL/api/admin/card-transactions/collect"

# 4. 카드사 청구 불일치 시연 (WRONG_BILL) 및 복구
curl -ksS -u "$SIM_AUTH" -X POST "$SIM_URL/sim/card/mode" \
  -H "Content-Type: application/json" \
  -d '{"mode":"WRONG_BILL","diffAmount":10000,"targetCardCompanyCode":"C01"}'
curl -ksS -u "$SIM_AUTH" -X POST "$SIM_URL/sim/card/mode" \
  -H "Content-Type: application/json" -d '{"mode":"NORMAL"}'

# 5. 은행 무응답 시연 (NO_RESPONSE) 및 복구
curl -ksS -u "$SIM_AUTH" -X POST "$SIM_URL/sim/bank/mode" \
  -H "Content-Type: application/json" -d '{"mode":"NO_RESPONSE","delayMs":5000}'
curl -ksS -u "$SIM_AUTH" -X POST "$SIM_URL/sim/bank/mode" \
  -H "Content-Type: application/json" -d '{"mode":"NORMAL"}'
```
