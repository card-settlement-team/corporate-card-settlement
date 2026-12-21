# infra

법인카드 정산·지급 시스템의 실행 환경. Docker Compose 서비스 구성, nginx 리버스 프록시, DB 초기화, 배포·백업·복구 스크립트, CI/CD를 다룸.
시스템 전체 소개와 기본 실행 방법은 [루트 README](../README.md) 참고.

## 서비스 구성

| 서비스 | 이미지 | 로컬 포트 | 메모리 제한 | 역할 |
|---|---|---|---|---|
| `oracle-db` | `gvenzl/oracle-free:23-slim-faststart` | 1521 | 3g | 메인 DB(`FREEPDB1`) |
| `postgres-db` | `postgres:16-alpine` | 5432 | 512m | 모의 카드사, 은행, ERP의 DB(서버별로 DB와 계정 분리) |
| `mock-card` | `./mock-card` 빌드 | 8081 | 512m | 모의 카드사 |
| `mock-bank` | `./mock-bank` 빌드 | 8082 | 512m | 모의 은행 |
| `mock-erp` | `./mock-erp` 빌드 | 8083 | 512m | 모의 ERP |
| `db-migrate` | `./backend` 빌드(backend와 같은 이미지) | 없음 | 512m | 스키마 계정으로 Flyway 마이그레이션 후 종료 |
| `backend` | `./backend` 빌드 | 8080 | 1536m | 메인 서버 |
| `frontend` | `./frontend` 빌드 | 3000 | 128m | 화면 정적 파일 서빙 |
| `nginx` | `./infra/nginx` 빌드 | 18080, 18443 | 128m | HTTPS 종료, 경로별 프록시, 제어판 기본 인증 |

- 로컬에서는 모든 포트를 `127.0.0.1`에만 바인딩함. 포트 번호는 `.env`에서 변경 가능
- 배포에서는 `docker-compose.prod.yml`이 모든 서비스의 포트를 `!reset`으로 지우고 nginx만 80, 443으로 공개. 이 문법 때문에 Docker Compose v2.24.4 이상 필요
- 기동 순서는 `oracle-db`가 healthy가 되면 `db-migrate`, `db-migrate`가 성공 종료하면 `backend`. 모의 서버 3개는 `postgres-db`가 healthy가 된 뒤 뜨고, `backend`는 모의 서버가 시작된 뒤 뜸
- 모든 컨테이너에 `TZ=Asia/Seoul`을 지정해 DB 시각과 서버 시각을 맞춤. JVM 컨테이너(`backend`, `db-migrate`, 모의 서버 3개)는 `-XX:MaxRAMPercentage=75`로 힙을 메모리 제한의 75%까지 사용
- 데이터는 named volume `oracle_data`, `mock_postgres_data`에 저장. `docker compose down`은 데이터를 유지하고, `down -v`는 삭제

## 폴더 구조

```
infra/
├── nginx/
│   ├── Dockerfile                  nginx 1.27 alpine + htpasswd, openssl, envsubst
│   ├── default.conf.template       경로별 라우팅, TLS, 보안 헤더
│   └── entrypoint.sh               기본 인증 파일과 자체 서명 인증서 생성 후 nginx 실행
├── oracle/init/01-init-accounts.sh     CCS_OWNER, CCS_APP 계정 생성
├── postgres/init/01-init-mock-dbs.sh   모의 서버별 DB와 계정 생성
├── scripts/
│   ├── deploy.sh                   배포, 헬스체크, 실패 시 롤백
│   ├── backup-db.sh                Oracle, PostgreSQL 백업
│   ├── restore-db.sh               백업 복구
│   └── healthcheck-diagnose.sh     전체 서비스 상태 진단
└── *.md                            배포, 운영, Testcontainers, 시연 상세 문서
```

## 환경변수

루트의 `.env.example`을 `.env`로 복사해 사용. `.env`는 Git에 올리지 않음.

| 구분 | 변수 |
|---|---|
| 필수 값 | `JWT_SECRET`, `ORACLE_PASSWORD`, `DB_OWNER_PASSWORD`, `DB_APP_PASSWORD`, `POSTGRES_SUPERUSER_PASSWORD`, `MOCK_CARD_DB_PASSWORD`, `MOCK_BANK_DB_PASSWORD`, `MOCK_ERP_DB_PASSWORD`, `POSTGRES_SUPERUSER`, `SIM_BASIC_AUTH_USER`, `SIM_BASIC_AUTH_PASSWORD` |
| 계정, DB 이름(기본값 있음) | `DB_OWNER_USER`, `DB_APP_USER`, `MOCK_*_DB`, `MOCK_*_DB_USER` |
| 로컬 포트 | `ORACLE_PORT`, `POSTGRES_PORT`, `MOCK_CARD_PORT`, `MOCK_BANK_PORT`, `MOCK_ERP_PORT`, `BACKEND_PORT`, `FRONTEND_PORT`, `NGINX_HTTP_PORT`, `NGINX_HTTPS_PORT` |
| nginx | `NGINX_SERVER_NAME`, `BACKEND_UPSTREAM`, `FRONTEND_UPSTREAM` |

- 필수 값이 비어 있으면 Compose가 실행 전에 오류로 중단함(`${VAR:?}`)
- `change_me_`로 시작하는 예시 값은 로컬에서는 그대로 동작하지만, `deploy.sh`는 이 값이 남아 있으면 배포를 거부함
- `DB_OWNER_PASSWORD`, `DB_APP_PASSWORD`에는 큰따옴표(`"`)와 줄바꿈을 쓸 수 없음(Oracle 초기화 스크립트에서 검사)
- 임의 값 생성 예시는 `openssl rand -base64 48`(JWT_SECRET), `openssl rand -base64 24`(비밀번호)

## nginx

| 경로 | 처리 |
|---|---|
| `/api/**` | `backend:8080`으로 프록시(응답 대기 30초) |
| `/sim/card/**`, `/sim/bank/**`, `/sim/erp/**` | 기본 인증 후 각 모의 서버의 `/sim/**`로 프록시 |
| 그 밖의 `/sim/**` | 기본 인증 후 404 |
| `/actuator/**` | 403 |
| 모의 서버 업무 API(`/transactions`, `/bills`, `/transfers`, `/journals` 등) | 403. 메인 서버만 내부망에서 호출 |
| `/healthz` | 200 `OK`(배포 헬스체크용) |
| 그 외 | `frontend:80`으로 프록시 |

- HTTP 요청은 HTTPS로 301 이동. 로컬은 `https://localhost:18443`처럼 포트를 붙이고, 배포(443)는 포트를 생략
- TLS 1.2, 1.3만 허용하고 HSTS, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY` 헤더를 붙임
- 기본 인증 파일은 컨테이너 시작 시 `.env` 값으로 만들고(bcrypt), 이미지와 로그에 남기지 않음. 모의 서버로 넘길 때는 `Authorization` 헤더를 지움
- 업스트림 주소를 변수와 Docker 내장 DNS(`127.0.0.11`)로 해석해, 일부 서비스가 아직 뜨지 않았어도 nginx가 기동됨
- 인증서가 마운트되지 않으면 시작 시 자체 서명 인증서를 생성. 배포 서버는 Let's Encrypt 인증서를 Git에 올리지 않는 `docker-compose.override.yml`로 마운트(방법은 [DEPLOYMENT_CD.md](DEPLOYMENT_CD.md))

## DB 초기화와 계정

- 초기화 스크립트는 볼륨이 비어 있는 첫 기동 때만 실행됨. 이후 `.env`의 비밀번호를 바꿔도 DB 계정에는 반영되지 않으므로, 처음부터 다시 만들려면 `docker compose down -v`로 볼륨을 지워야 함
- Oracle은 스키마 소유 계정 `CCS_OWNER`(테이블, 시퀀스, 뷰 생성 권한)와 앱 계정 `CCS_APP`(접속 권한만)을 만듦. 테이블과 앱 계정 권한은 `db-migrate`가 Flyway(V1, V2)로 생성. 기록 테이블에 SELECT, INSERT만 허용하는 권한 설계는 [backend README](../backend/README.md#db와-마이그레이션) 참고
- `CCS_OWNER` 비밀번호는 `oracle-db`와 `db-migrate`에만 전달하고, `backend`는 `CCS_APP`으로만 접속
- PostgreSQL은 모의 서버마다 DB와 계정을 따로 만들고, 각 DB의 PUBLIC 권한을 회수해 다른 모의 서버의 DB에 접근하지 못하게 함. 테이블은 모의 서버가 기동 시 각자 Flyway로 생성

## 로컬 실행

```bash
cp .env.example .env
docker compose up -d --build
docker compose ps -a              # db-migrate는 Exited (0), 나머지는 running이면 정상
docker compose logs -f backend    # 서비스별 로그
```

- 접속 주소는 `https://localhost:18443`. 자체 서명 인증서라 브라우저 경고가 뜸. 3000번 포트의 `frontend`는 정적 파일만 서빙하고 `/api`를 프록시하지 않으므로 화면은 nginx 주소로 접속
- 서비스 하나만 다시 띄울 때는 `docker compose up -d --build backend`. `--no-deps`를 붙이면 `db-migrate`가 실행되지 않아 새 마이그레이션이 반영되지 않음
- 설정 검증은 `docker compose config --quiet`, 배포 조합 검증은 `docker compose -f docker-compose.yml -f docker-compose.prod.yml config --quiet`

## 배포

GitHub Actions의 `deploy-cd` 워크플로를 수동으로 실행하면, 서버에 SSH로 접속해 `infra/scripts/deploy.sh`를 실행함.

| 입력 | 기본값 | 설명 |
|---|---|---|
| `environment` | `staging` | 배포 대상(`staging`, `production`). GitHub Environment 이름 |
| `target_ref` | `develop` | 배포할 브랜치, 태그, 커밋 |
| `dry_run` | `true` | 실제 변경 없이 점검과 실행 계획만 확인 |
| `health_timeout` | `180` | 헬스체크 최대 대기 시간(초) |

### 워크플로 단계

1. 입력값과 필수 Secrets 형식 검증
2. Lightsail 인스턴스가 설정된 경우 현재 러너 IP(`/32`)만 SSH 포트에 임시로 열고, SSH 연결을 최대 5회(10초 간격) 시도
3. 서버에서 대상 ref의 최신 `deploy.sh`를 꺼내 실행
4. 성공, 실패와 관계없이 임시로 연 SSH 규칙을 제거

같은 환경의 배포는 동시에 하나만 실행되도록 `concurrency`로 묶음.

### `deploy.sh` 단계

1. 사전 점검. `.env` 존재, `change_me_` 값 미잔존, 추적 파일에 커밋하지 않은 변경 없음
2. 현재 커밋을 기록하고 앱 이미지에 `:rollback` 태그를 붙임
3. 대상 ref 체크아웃, Compose 설정 검증, 이미지 빌드
4. 배포 전 DB 백업(`backup-db.sh`). 백업 중에는 앱 서비스와 Oracle이 잠시 멈춤. 첫 배포처럼 `oracle-db` 컨테이너가 없으면 생략
5. DB 컨테이너는 다시 만들지 않고 앱 서비스만 교체. `backend`를 올릴 때 `db-migrate`가 먼저 실행됨
6. 헬스체크. nginx `/healthz`(TLS), 메인 서버와 모의 서버의 `/actuator/health` UP, 프론트엔드 `/healthz`와 `/login`
7. 헬스체크가 실패하면 `:rollback` 이미지와 직전 정상 커밋으로 앱을 되돌림. DB는 되돌리지 않고 마지막 백업 경로를 출력하므로, 마이그레이션이 원인이면 `restore-db.sh`로 직접 복구

- 3, 4단계(빌드, 백업)에서 실패하면 운영 중인 컨테이너를 건드리지 않고 중단
- 서버에서 직접 실행할 때 쓰는 옵션은 `--ref`, `--health-timeout`, `--skip-git`, `--dry-run`, `--rollback-only`(직전 정상 상태로 수동 롤백)

### GitHub 설정

| 구분 | 이름 |
|---|---|
| Secrets(필수) | `DEPLOY_HOST`, `DEPLOY_USER`, `DEPLOY_SSH_KEY`, `DEPLOY_PATH`, `DEPLOY_SSH_KNOWN_HOSTS` |
| Secrets(선택) | `DEPLOY_PORT`, `AWS_LIGHTSAIL_ACCESS_KEY_ID`, `AWS_LIGHTSAIL_SECRET_ACCESS_KEY` |
| Variables(선택) | `LIGHTSAIL_INSTANCE_NAME`(설정 시 SSH 임시 개방 사용), `AWS_DEPLOY_REGION`(기본값 `ap-southeast-2`) |

- AWS 키는 Lightsail 방화벽 조회, 변경 권한 2개(`GetInstancePortStates`, `PutInstancePublicPorts`)만 가진 배포 전용 IAM 사용자 키
- 서버 초기 설정(Docker, 방화벽, SSH, 인증서)은 [DEPLOYMENT_CD.md](DEPLOYMENT_CD.md) 참고

## 백업과 복구

| 스크립트 | 하는 일 |
|---|---|
| `backup-db.sh` | 쓰기 서비스(backend, 모의 서버)를 잠시 멈추고 PostgreSQL은 `pg_dumpall`(.sql.gz), Oracle은 컨테이너를 멈춘 뒤 볼륨을 tar.gz로 저장. 테이블별 행 수 manifest와 SHA-256 파일을 함께 만들고, 끝나면 원래 실행 중이던 서비스만 다시 띄움 |
| `restore-db.sh` | `--confirm` 없이는 덮어쓰지 않음. 체크섬 확인 후 복구하고, 복구 뒤 `flyway_schema_history`와 manifest 행 수를 대조 |
| `healthcheck-diagnose.sh` | 컨테이너 상태, 각 서비스 헬스체크, 디스크 사용률, `.env` 권한(600)과 예시 비밀번호 잔존을 점검하고 실패한 서비스의 최근 로그를 출력. 장애 시 종료 코드 1 |

```bash
./infra/scripts/backup-db.sh --backup-dir /var/backups/card-settlement
./infra/scripts/restore-db.sh --confirm \
  --postgres-backup /var/backups/card-settlement/postgres_YYYYMMDD_HHMMSS.sql.gz \
  --oracle-backup /var/backups/card-settlement/oracle_data_YYYYMMDD_HHMMSS.tar.gz
./infra/scripts/healthcheck-diagnose.sh --log-tail 50
```

- 백업 기본 위치는 `/var/tmp/card-settlement-backups`, 보관 기간은 7일(`--retention-days`). 배포 전 백업은 `/var/backups/card-settlement`에 저장
- 세 스크립트는 기본으로 `docker-compose.prod.yml`을 함께 읽음. 로컬에서 백업이나 복구를 할 때는 `USE_PROD_COMPOSE=false ./infra/scripts/backup-db.sh`처럼 붙여야, 서비스를 다시 띄울 때 배포용 설정(포트 제거)으로 바뀌지 않음
- 앱은 롤백해도 DB는 자동으로 되돌리지 않음. 복구 판단 기준은 [OPS_RUNBOOK_AND_SECURITY.md](OPS_RUNBOOK_AND_SECURITY.md) 참고

## 문제 해결

| 증상 | 확인할 것 |
|---|---|
| `docker compose up`이 `... is required`로 바로 실패 | `.env`가 없거나 필수 값이 비어 있음 |
| `oracle-db`가 healthy가 되지 않음 | 첫 기동은 DB 초기화로 시간이 걸림. `docker compose logs oracle-db`에서 초기화 스크립트 오류 확인 |
| `db-migrate`가 실패해 `backend`가 뜨지 않음 | `docker compose logs db-migrate` 확인. 볼륨을 만든 뒤 `.env`의 `DB_OWNER_PASSWORD`를 바꿨다면 DB 계정 비밀번호와 달라져 접속이 실패함 |
| `address already in use` | `.env`에서 해당 포트 변수를 비어 있는 포트로 변경 |
| nginx 설정을 고쳤는데 반영되지 않음 | 템플릿은 이미지에 들어가므로 `docker compose up -d --build nginx`로 다시 빌드. 문법은 `docker compose exec nginx nginx -t`로 확인 |
| 배포 후 상태 점검 | `./infra/scripts/healthcheck-diagnose.sh --log-tail 50` |

## CI

| 워크플로 | 실행 조건 | 검증 내용 |
|---|---|---|
| `backend-ci` | develop, main 대상 PR, develop push | 모의 서버 이미지 3개를 빌드한 뒤 `./gradlew build`(Testcontainers 테스트 포함) |
| `mock-card-ci`, `mock-bank-ci`, `mock-erp-ci` | 해당 폴더가 바뀐 develop, main 대상 PR과 develop push | `./gradlew clean build`(Testcontainers PostgreSQL), Docker 이미지 빌드 |
| `frontend-ci` | `frontend/`가 바뀐 develop, main 대상 PR과 push | 린트, 타입 검사, 배포 빌드, Docker 빌드, 이미지에 MSW 파일이 없는지 확인 |
| `deploy-cd` | 수동 실행 | 위 배포 절차 |

## 리소스 실측

AWS Lightsail Staging 서버(4 vCPU, 16 GiB)에서 ERP 정상, 장애 복구, 반대 분개 흐름을 실행했을 때 컨테이너 8개의 메모리 합계는 약 3.04 GiB. 가장 많이 쓰는 `oracle-db`가 제한 3g의 약 71%, 나머지는 모두 40% 미만. 서버 사양 산정은 [DEPLOYMENT_CD.md](DEPLOYMENT_CD.md) 참고.

## 상세 문서

| 문서 | 내용 |
|---|---|
| [DEPLOYMENT_CD.md](DEPLOYMENT_CD.md) | 서버 사양, Ubuntu 초기 설정, 방화벽, GitHub Secrets, 인증서 발급과 갱신 |
| [OPS_RUNBOOK_AND_SECURITY.md](OPS_RUNBOOK_AND_SECURITY.md) | 운영 점검, 정기 백업 등록, 배포 실패 시 DB 복구 판단 |
| [TESTCONTAINERS_GUIDE.md](TESTCONTAINERS_GUIDE.md) | 모의 서버 컨테이너 테스트 구성 가이드. 실제 구현은 `backend/src/test/java/com/cardsettlement/support/MockServerTestSupport.java` |
| [DEMO_SCENARIO.md](DEMO_SCENARIO.md) | 시연 순서와 장애 시나리오 |
