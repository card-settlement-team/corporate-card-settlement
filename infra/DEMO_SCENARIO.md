# 법인카드 정산 시스템 E2E 검증 및 시연 시나리오 가이드

이 문서는 최신 설계 문서(`기획서 v0.0.9`, `API·인터페이스·테이블 정의서 v0.0.14`)와 실제 구현된 백엔드 컨트롤러·DTO·상태 상수를 기준으로 전체 정산 업무(정상 시나리오 + 이체 2인 승인 + 6종 장애 시나리오), 시연 데이터 백업·복구 관리, 그리고 전체 E2E 검증 체크리스트를 정리한 런북입니다.

---

## 1. 시연용 초기 계정 및 법인카드 (`V5__insert_initial_data.sql` / `mock-card V4` 기준)

> 공통 초기 비밀번호: `password1234` (외부 공개 서버 배포 전 반드시 보안 대책 적용 — [infra/OPS_RUNBOOK_AND_SECURITY.md](./OPS_RUNBOOK_AND_SECURITY.md) 참고)

| 역할 | 로그인 ID | 성명 | 소속 | 시연 담당 단계 |
| --- | --- | --- | --- | --- |
| **시스템관리자 (`ADMIN`)** | `admin` | 시스템관리자 | 경영지원본부 | 카드 거래 즉시 수집 (`/api/admin/**`), 잠금 해제, 감사 이력, 시연 제어판 |
| **일반직원 (`EMPLOYEE`)** | `kim.employee` | 김직원 | 영업1팀 | 카드 사용·결의 작성 및 제출 |
| **부서 결재자 (`APPROVER`)** | `kim.manager` | 김팀장 | 영업1팀 | 결의 승인/반려 |
| **재무담당 1 (`FINANCE`)** | `finance.lee` | 이재무 | 재무팀 | 월 마감, 청구 대사, **이체 등록**, 은행 이체 대사 |
| **재무담당 2 (`FINANCE`)** | `finance.park` | 박재무 | 재무팀 | **이체 2인 승인** (등록자와 다른 재무 담당자) |

### 시연 권장 법인카드 (Oracle `V5` · `mock-card V4` 동기화 완료)
- **카드사 A (`C01`) — 김직원 카드**: `cardRefNo = C01-0000000007`, 뒷자리 `1007`, 소지자 `김직원`
- **카드사 A (`C01`) — 김팀장 카드**: `cardRefNo = C01-0000000001`, 뒷자리 `1001`, 소지자 `김팀장`
- **카드사 B (`C02`) — 이재무 카드**: `cardRefNo = C02-0000000001`, 뒷자리 `2001`, 소지자 `이재무`

> **주의 (월 마감 제약)**: `MonthlyClosingService`는 **종료된 과거 월만 마감**을 허용합니다(`!closingMonth.isBefore(YearMonth.now())` 시 `400 INVALID_CLOSING_MONTH`). 2026년 12월 시연 시 마감·청구 대사·이체 대상 월은 **`2026-11`**을 사용하며, 제어판 `[카드 사용 발생]` 화면의 **사용 일시 `'지난달'`** 옵션으로 2026년 11월 거래를 생성합니다.

---

## 2. 정상 시나리오 실행 순서

| 단계 | 실행 주체 / 경로 | 실행 내용 | 예상 결과 |
| :---: | --- | --- | --- |
| **1** | 제어판 (`/admin/simulator` → `[카드 사용 발생]`, `POST /sim/card/transactions`, Basic Auth) | `C01-0000000007`(김직원) `APPROVAL` 55,000원 승인 거래 발생 (**사용 일시 `'지난달'`** 선택 또는 `transactedAt`: `2026-11-15T12:00:00+09:00`) | `200 OK`, `approvalNo`(예: `APP00000001`) 발급 |
| **2** | `admin` (`POST /api/admin/card-transactions/collect`) | 백엔드 카드 거래 즉시 수신 실행 | `200 OK`, **`savedCount >= 1`** (`receivedCount >= 1`)<br>*(※ 수집 조회 구간 중첩으로 정상 상황에서도 `duplicateCount > 0`이 발생할 수 있으므로 신규 거래 수신 성공 기준은 `savedCount >= 1`로 확인)* |
| **3** | `kim.employee` (`/my/claims/new`, `POST /api/claims` → `POST /api/claims/{claimId}/submit`, `Idempotency-Key` 필수) | 수집된 카드 거래 선택 후 결의 작성 및 상신 | 결의 상태 `DRAFT` → `SUBMITTED` |
| **4** | `kim.manager` (`/approvals` → `GET /api/approvals`, 승인 `POST /api/claims/{claimId}/approve`) | 부서 결재함에서 결의 승인 | 결의 `APPROVED` 및 자동 분개 전표 생성 (`GET /api/journal-entries` 확인) |
| **5** | `finance.lee` (`POST /api/closings/2026-11/runs`) | 종료 월(`2026-11`) 월 마감 배치 실행 및 `GET /api/closings/2026-11` 폴링 | `202 Accepted` (`CLOSING`) → 배부 + 카드사 청구 대사 완료 (**`CONFIRMED`** 또는 **`MISMATCH`**) |
| **6** | `finance.lee` (`GET /api/reconciliations/card-bills?month=2026-11`) | 카드사 청구 대사 결과 확인 | 정상 시 `mismatchCount = 0`, 마감 상태 **`CONFIRMED`**(확정) 확인 |
| **7** | `finance.lee` → `finance.park` (`/finance/transfers`) | **이체 2인 승인 절차 수행** (아래 3절 상세 절차) | `finance.lee` 등록(`PENDING`) → `finance.park` 승인(`202` → `DONE`) |
| **8** | `finance.lee` (`POST /api/reconciliations/bank-transfers?date=YYYY-MM-DD`) | 일자별 은행 이체 대사 실행 | `200 OK`, `mismatchCount = 0`, 정산 완료 |

---

## 3. 카드 대금 이체 2인 승인 시연 절차 (`v0.0.14` 내부 통제)

> 실제 구현 기준(`TransferController` / `TransferService` / `PaymentTransfer`): 승인 대기 상태 코드는 `PENDING`(화면 표기: 승인 대기 / 기획서 명칭: `PENDING_APPROVAL`)이며, 등록과 승인 요청 모두 **유효한 UUID 형식의 `Idempotency-Key` 헤더**가 필수입니다. (신규 요청마다 새 UUID를 발급하고, 동일 요청 재전송 시에만 기존 UUID를 재사용하며, 이체 등록과 승인에는 서로 다른 UUID를 사용합니다.)

| 단계 | 실행 주체 | API / 화면 동작 | 예상 응답 및 검증 포인트 |
| :---: | --- | --- | --- |
| **3-1** | `finance.lee` | 이체 대상 미리보기 확인<br>`GET /api/transfers/preview?month=2026-11` | 마감 확정(`CONFIRMED`) 월의 카드사별 청구 총액 확인 (마감 미확정 시 `409 CLOSING_NOT_CONFIRMED`) |
| **3-2** | `finance.lee` | 이체 등록<br>`POST /api/transfers`<br>Header: `Idempotency-Key: 11111111-1111-4111-8111-111111111111`<br>Body: `{"billingMonth":"2026-11"}` | `201 Created`, `status = "PENDING"` (승인 대기)<br>※ 이 시점에는 **모의 은행에 이체 요청이 전송되지 않음** (`GET /api/transfers/{transferNo}`에서 `status = "PENDING"` 유지 및 은행 요청 이력 미존재 확인) |
| **3-3** | `finance.lee` | **등록자 본인 승인 시도 (차단 검증)**<br>`POST /api/transfers/{transferNo}/approve`<br>Header: `Idempotency-Key: 22222222-2222-4222-8222-222222222222` | `403 Forbidden`<br>`code = "SELF_TRANSFER_APPROVAL_NOT_ALLOWED"`<br>상태 `PENDING` 유지, 은행 미전송 |
| **3-4** | `finance.park` | **다른 재무 담당자 승인**<br>`POST /api/transfers/{transferNo}/approve`<br>Header: `Idempotency-Key: 33333333-3333-4333-8333-333333333333` | `202 Accepted` (`PENDING` → `REQUESTED`)<br>커밋 직후(`afterCommit`) 모의 은행 `POST /transfers` 비동기 실행 |
| **3-5** | `finance.park` | 이체 완료 및 은행 기록 확인<br>`GET /api/transfers/{transferNo}` | `status = "DONE"`, `approvedBy = "finance.park"`<br>이체 대사(`POST /api/reconciliations/bank-transfers?date=YYYY-MM-DD`)에서 해당 `transferNo` 1건 일치 확인 |
| **3-6** | `finance.park` | **중복 승인 및 멱등 처리 확인**<br>① 동일 요청 재전송: `Idempotency-Key: 33333333-3333-4333-8333-333333333333` 재사용<br>② 신규 요청 재승인: 새 `Idempotency-Key: 44444444-4444-4444-8444-444444444444` 호출 | ① 최초 `202 Accepted` 응답을 그대로 멱등 재생 (은행 중복 요청 없음)<br>② 이미 승인된 건이므로 `409 Conflict`, `code = "TRANSFER_NOT_APPROVABLE"` 반환 |

---

## 4. 장애 시나리오 6종 실행 및 복구 절차

*(제어판 API는 Nginx `/sim/**` Basic Auth 필수; 시연 UI `/admin/simulator` 또는 `curl` 사용)*

| 시나리오 | 장애 주입 요청 | 검증 동작 및 예상 결과 | 복구 방법 |
| --- | --- | --- | --- |
| **1. `DUPLICATE`** (중복 카드 거래 수집 방지) | `POST /sim/card/mode`<br>`{"mode":"DUPLICATE"}` | `DUPLICATE` 모드에서 신규 승인 거래를 생성한 뒤 `POST /api/admin/card-transactions/collect` 실행 → `mock-card`가 동일 거래를 중복 포함해 반환해도 Oracle DB 및 직원 화면(`/my/card-transactions`)에는 **1건만 저장·표시**되고 응답의 **`duplicateCount` 증가** 확인 | `POST /sim/card/mode`<br>`{"mode":"NORMAL"}` |
| **2. `WRONG_BILL`** (청구 금액 불일치 감지) | `POST /sim/card/mode`<br>`{"mode":"WRONG_BILL","diffAmount":10000,"cardCompanyCode":"C01"}` | `POST /api/closings/2026-11/runs` 실행 → `GET /api/closings/2026-11` 상태 **`MISMATCH`**, `GET /api/reconciliations/card-bills?month=2026-11`에서 청구 금액 `+10,000원` 차이 및 `mismatchCount >= 1` 감지 | `POST /sim/card/mode`<br>`{"mode":"NORMAL"}` 후 마감 재실행 → **`CONFIRMED`** 확인 |
| **3. `DELAY`** (은행 응답 지연 처리) | `POST /sim/bank/mode`<br>`{"mode":"DELAY","delayMillis":2000}` | 이체 승인 시 설정 시간(약 2초) 지연 후 타임아웃 이내이면 정상 `DONE` 응답 확인 | `POST /sim/bank/mode`<br>`{"mode":"NORMAL"}` |
| **4. `NO_RESPONSE`** (은행 무응답 및 자동/수동 재조회 복구) | `POST /sim/bank/mode`<br>`{"mode":"NO_RESPONSE","delayMillis":5000}` *(미지정 시 기본 60초)* | 이체 승인 시 클라이언트 타임아웃으로 **`PROCESSING`(처리 중)** 전환. 모의 은행은 응답 지연 전 이미 이체를 처리(커밋)했으며 상태 조회 API(`GET /transfers/{transferNo}`)는 `NO_RESPONSE` 모드에서도 정상 응답하므로, **`NORMAL` 복구 없이 약 30초 후 첫 자동 재조회** 또는 화면의 **`[다시 조회]`**(`POST /api/transfers/{transferNo}/inquiry`)로 즉시 **`DONE`** 확인. 같은 `transferNo`/`Idempotency-Key`로 재전송해도 실제 출금은 **1건**만 처리됨 | 이후 정상 이체 테스트를 위해 `POST /sim/bank/mode`<br>`{"mode":"NORMAL"}` 복귀 |
| **5. `BANK_RECORD_DIFF`** (은행 이체 대사 불일치 감지) | `POST /sim/bank/mode`<br>`{"mode":"BANK_RECORD_DIFF","diffAmount":5000,"transferNo":"<이체번호>"}` | `POST /api/reconciliations/bank-transfers?date=YYYY-MM-DD` 실행 → 모의 은행 이체 내역 금액 `+5,000원` 변조 및 대사 `mismatchCount >= 1` 감지 | `POST /sim/bank/mode`<br>`{"mode":"NORMAL"}` 후 은행 이체 대사 재실행 |
| **6. `ERP FAILURE`** (ERP 장애 및 복구 자동 재전송) | `POST /sim/erp/mode`<br>`{"mode":"FAILURE"}` | 결의 승인(정상 전표) 또는 승인 거래 취소·수집(반대 분개 `REVERSAL`) 시 아웃박스가 10초 주기로 전송 시도 → `503 ERP_UNAVAILABLE` 응답으로 `GET /api/erp-outbox` 상태 **`RETRY_WAIT`** 전환(결의 승인은 성공 유지, 모의 ERP 미수신) → `NORMAL` 복구 후 30초 재시도 주기(`FIRST_RETRY_DELAY`)에서 자동 **`SENT`** 전환 및 `GET /sim/erp/journals` 수신(`requestCount = 1`, 중복 0건) 확인 | `POST /sim/erp/mode`<br>`{"mode":"NORMAL"}` 후 자동 재전송 대기 |

---

## 5. 발표용 시작점 데이터 관리 (기준점 백업 → 리허설 → 원복 절차)

발표 리허설 전 **2026년 11월 마감이 아직 실행되지 않은 깨끗한 시작 상태(`OPEN`)**를 백업해 두고, 리허설 종료 후 시작점으로 정확히 원복하는 표준 절차입니다.

> **핵심 원칙**:
> - **2026년 11월 마감을 미리 실행하지 않습니다.** (`GET /api/closings/2026-11` → `status: "OPEN"` 유지)
> - 2026년 11월 기초 거래가 필요하면 제어판 `[카드 사용 발생]`의 **사용 일시 `'지난달'`** 기능을 활용해 준비합니다.
> - 로컬 환경에서 실행할 때는 스크립트 앞에 `USE_PROD_COMPOSE=false`를 붙입니다. Staging/운영 서버에서는 생략합니다(기본값 `true`).

### 5-1. 전체 8개 서비스 초기 상태 확인
```bash
./infra/scripts/healthcheck-diagnose.sh --verbose
```

### 5-2. 모의 서버 `NORMAL` 초기화 및 시작점 데이터 준비
```bash
export BASE_URL="https://<YOUR_DOMAIN>"   # 로컬은 https://localhost:18443
export SIM_AUTH="simadmin:<SIM_BASIC_AUTH_PASSWORD>"

curl -ksS -u "$SIM_AUTH" -X POST "$BASE_URL/sim/card/mode" -H "Content-Type: application/json" -d '{"mode":"NORMAL"}'
curl -ksS -u "$SIM_AUTH" -X POST "$BASE_URL/sim/bank/mode" -H "Content-Type: application/json" -d '{"mode":"NORMAL"}'
curl -ksS -u "$SIM_AUTH" -X POST "$BASE_URL/sim/erp/mode"  -H "Content-Type: application/json" -d '{"mode":"NORMAL"}'
```
- 제어판 `[카드 사용 발생]`에서 **사용 일시 `'지난달'`** 기능으로 11월 기초 거래가 필요한 경우에만 준비하며, **11월 월 마감(`POST /api/closings/2026-11/runs`)은 절대 실행하지 않습니다.**

### 5-3. 11월 마감 미실행(`OPEN`) 상태에서 시작점 Oracle · PostgreSQL 백업 (`backup-db.sh`)
```bash
# --retention-days 0 으로 설정해 시연 기준점 백업이 자동 삭제되지 않도록 보관
./infra/scripts/backup-db.sh \
  --backup-dir /var/backups/card-settlement/demo-baseline \
  --retention-days 0

ls -lh /var/backups/card-settlement/demo-baseline
```
> 생성 파일: `postgres_<YYYYMMDD_HHMMSS>.sql.gz`(+`.sha256`, `mock_card`/`mock_bank`/`mock_erp` 전체 포함), `oracle_data_<YYYYMMDD_HHMMSS>.tar.gz`(+`.sha256`), `manifest_<YYYYMMDD_HHMMSS>.txt`(+`.sha256`, DB 테이블별 행 수 기록).

### 5-4. 전체 리허설 실행
- 2절(정상 시나리오 — 11월 마감 `CONFIRMED` 포함), 3절(이체 2인 승인), 4절(장애 6종)을 실제 브라우저와 API로 리허설합니다.

### 5-5. 백업 체크섬 검증
```bash
cd /var/backups/card-settlement/demo-baseline
sha256sum -c manifest_<TS>.txt.sha256 postgres_<TS>.sql.gz.sha256 oracle_data_<TS>.tar.gz.sha256
# macOS 로컬일 경우: shasum -a 256 -c manifest_<TS>.txt.sha256 postgres_<TS>.sql.gz.sha256 oracle_data_<TS>.tar.gz.sha256
```

### 5-6. 시연 시작점으로 데이터 복구 (`restore-db.sh`)
```bash
cd /opt/corporate-card-settlement
./infra/scripts/restore-db.sh --confirm \
  --postgres-backup /var/backups/card-settlement/demo-baseline/postgres_<TS>.sql.gz \
  --oracle-backup   /var/backups/card-settlement/demo-baseline/oracle_data_<TS>.tar.gz \
  --manifest        /var/backups/card-settlement/demo-baseline/manifest_<TS>.txt
```
> `restore-db.sh`는 내부적으로 `.sha256` 무결성 검증, `backend`·모의 서버 3종 중지, PostgreSQL/Oracle 복원, `flyway_schema_history`·매니페스트 행 수 대조 검증을 수행한 뒤 `db-migrate` 성공 확인 후 기존 실행 서비스만 자동 재기동합니다(기존 Docker 볼륨 미삭제, 모의 서버 재기동 시 자동 `NORMAL` 초기화).

### 5-7. 복구 후 헬스체크
```bash
./infra/scripts/healthcheck-diagnose.sh --verbose
```

### 5-8. 복구 후 시작 상태(11월 마감 미실행 포함) 검증
```bash
# 1) 모의 서버 3곳 모두 NORMAL 확인
curl -ksS -u "$SIM_AUTH" "$BASE_URL/sim/card/mode"
curl -ksS -u "$SIM_AUTH" "$BASE_URL/sim/bank/mode"
curl -ksS -u "$SIM_AUTH" "$BASE_URL/sim/erp/mode"

# 2) 2026년 11월 마감 상태가 OPEN(미실행)으로 원복되었는지 확인 (finance.lee JWT 사용)
curl -ksS -H "Authorization: Bearer $FINANCE_JWT" "$BASE_URL/api/closings/2026-11"
# 기대 응답: "status": "OPEN", "latestRun": null

# 3) 리허설 중 생성된 ERP 수신 전표가 시작점 상태로 원복되었는지 확인
curl -ksS -u "$SIM_AUTH" "$BASE_URL/sim/erp/journals"
```

### 비상 복구 절차 (발표 중 장애 모드 잔존 시)
- `docker compose -f docker-compose.yml -f docker-compose.prod.yml restart mock-card mock-bank mock-erp` 실행 시(`ApplicationReadyEvent`) 3개 모의 서버가 즉시 `NORMAL` 모드로 초기화됩니다. (데이터 볼륨 유지, **절대 `down -v` 금지**)

---

## 6. 전체 E2E 검증 체크리스트

- [ ] **인프라·보안**: 8개 상시 컨테이너 healthy & `db-migrate` `Exited (0)` (`healthcheck-diagnose.sh --verbose` 통과), `backend` 내 `DB_OWNER_*` 미노출, Nginx `80/443` 외 포트 비노출, `/sim/**` Basic Auth 적용, 외부 `/journals`·`/transactions`·`/transfers`·`/actuator/**` `403` 차단
- [ ] **인증·내부 통제**: JWT 로그인, 5회 실패 잠금 및 관리자 해제(`admin`), 사용자 감사 이력 조회 확인
- [ ] **정상 정산 흐름**: 제어판 `'지난달'` 카드 승인(`C01-0000000007`) → 거래 즉시 수신(`savedCount >= 1`) → `kim.employee` 결의 제출 → `kim.manager` 승인(`POST /api/claims/{claimId}/approve`, 예산 통제·전표 생성) → `finance.lee` `2026-11` 월 마감·청구 대사(**`CONFIRMED`**)
- [ ] **이체 2인 승인**: `finance.lee` 등록(`PENDING`, 은행 미전송) → 본인 승인 `403` 차단 → `finance.park` 승인(`202` → `DONE`) → 동일 키 멱등 재생 & 다른 키 `409` 차단 → 은행 이체 대사(`mismatchCount=0`)
- [ ] **장애 6종 및 복구**: `DUPLICATE`(신규 거래 1건 저장·`duplicateCount` 증가), `WRONG_BILL`(`MISMATCH`→복구 후 `CONFIRMED`), `DELAY`, `NO_RESPONSE`(승인 타임아웃→`PROCESSING`, 모의 은행 기처리·조회 API 정상 응답으로 `NORMAL` 복구 없이 약 30초 후 첫 자동 재조회 또는 `[다시 조회]`로 `DONE` 확인, 재전송해도 출금 1건), `BANK_RECORD_DIFF`, `ERP FAILURE`(승인 성공·아웃박스 `RETRY_WAIT`→`NORMAL` 복구 후 자동 `SENT`·반대 분개 `REVERSAL` 전송·`requestCount = 1` 확인)
- [ ] **백업·복구 리허설**: 11월 마감 미실행(`OPEN`) 상태에서 기준점 `backup-db.sh` 생성 → 리허설(11월 마감 실행 포함) → 체크섬 확인 → `restore-db.sh --confirm` 원복 → `GET /api/closings/2026-11` `OPEN` 원복 확인
