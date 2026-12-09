# 법인카드 정산 시스템 E2E 검증 및 발표 시연 시나리오 가이드

이 문서는 최신 설계 문서(`기획서 v0.0.9`, `API·인터페이스·테이블 정의서 v0.0.14`)와 실제 구현된 API를 기준으로 전체 정산 업무(정상 시나리오 + 이체 2인 승인 + 6종 장애 시나리오), 시연 데이터 백업·복구 관리, 그리고 12월 11일 발표 전 전체 E2E 체크리스트를 정리한 런북입니다.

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

> **주의 (월 마감 제약)**: `MonthlyClosingService`는 **종료된 과거 월만 마감**을 허용합니다(`!closingMonth.isBefore(YearMonth.now())` 시 `400 INVALID_CLOSING_MONTH`). 2026년 12월 시연 시 마감·청구 대사·이체 대상 월은 **`2026-11`**을 사용합니다.

---

## 2. 정상 시나리오 실행 순서

| 단계 | 실행 주체 / 경로 | 실행 내용 | 예상 결과 |
| :---: | --- | --- | --- |
| **1** | 제어판 (`POST /sim/card/transactions`, Basic Auth) | `C01-0000000007`(김직원) `APPROVAL` 55,000원 승인 거래 발생 (`transactedAt`: `2026-11-15T12:00:00+09:00`) | `200 OK`, `approvalNo`(예: `APP00000001`) 발급 |
| **2** | `admin` (`POST /api/admin/card-transactions/collect`) | 백엔드 카드 거래 즉시 수집 실행 | `200 OK`, `receivedCount >= 1`, `savedCount >= 1`, `duplicateCount = 0` |
| **3** | `kim.employee` (`/my/claims/new`, `POST /api/claims` → `POST /api/claims/{id}/submit`) | 수집된 카드 거래 선택 후 결의 작성 및 상신 | 결의 상태 `SUBMITTED` |
| **4** | `kim.manager` (`/approvals`, `POST /api/approvals/{id}/approve`) | 부서 결재함에서 결의 승인 | 결의 `APPROVED` 및 자동 분개 전표 생성 (`GET /api/journal-entries` 확인) |
| **5** | `finance.lee` (`POST /api/closings/2026-11/runs`) | 종료 월(`2026-11`) 월 마감 배치 실행 및 `GET /api/closings/2026-11` 폴링 | `202 Accepted` → 배부 + 카드사 청구 대사 완료 (`CLOSED` 또는 `MISMATCH`) |
| **6** | `finance.lee` (`GET /api/reconciliations/card-bills?month=2026-11`) | 카드사 청구 대사 결과 확인 | 정상 시 `mismatchCount = 0`, 마감 상태 `CLOSED` 확정 |
| **7** | `finance.lee` → `finance.park` (`/finance/transfers`) | **이체 2인 승인 절차 수행** (아래 3절 상세 절차) | `finance.lee` 등록(`PENDING`) → `finance.park` 승인(`202` → `DONE`) |
| **8** | `finance.lee` (`POST /api/reconciliations/bank-transfers?date=YYYY-MM-DD`) | 일자별 은행 이체 대사 실행 | `200 OK`, `mismatchCount = 0`, 정산 완료 |

---

## 3. 카드 대금 이체 2인 승인 시연 절차 (`v0.0.14` 내부 통제)

> 실제 구현 기준(`TransferController` / `TransferService`): 승인 대기 상태 코드는 `PENDING`(화면 표기: 승인 대기 / 기획서 명칭: `PENDING_APPROVAL`)이며, 등록과 승인 요청 모두 `Idempotency-Key` 헤더가 필수입니다.

| 단계 | 실행 주체 | API / 화면 동작 | 예상 응답 및 검증 포인트 |
| :---: | --- | --- | --- |
| **3-1** | `finance.lee` | 이체 대상 미리보기 확인<br>`GET /api/transfers/preview?month=2026-11` | 마감 확정 월의 카드사별 청구 총액 확인 (마감 미확정 시 `409 CLOSING_NOT_CONFIRMED`) |
| **3-2** | `finance.lee` | 이체 등록<br>`POST /api/transfers`<br>Header: `Idempotency-Key: reg-2026-11-01`<br>Body: `{"billingMonth":"2026-11"}` | `201 Created`, `transferStatus = "PENDING"` (승인 대기)<br>※ 이 시점에는 **모의 은행에 이체 요청이 전송되지 않음** (`GET /sim/bank/transfers`에 미존재) |
| **3-3** | `finance.lee` | **등록자 본인 승인 시도 (차단 검증)**<br>`POST /api/transfers/{transferNo}/approve`<br>Header: `Idempotency-Key: self-approve-01` | `403 Forbidden`<br>`code = "SELF_TRANSFER_APPROVAL_NOT_ALLOWED"`<br>상태 `PENDING` 유지, 은행 미전송 |
| **3-4** | `finance.park` | **다른 재무 담당자 승인**<br>`POST /api/transfers/{transferNo}/approve`<br>Header: `Idempotency-Key: park-approve-01` | `202 Accepted` (`PENDING` → `REQUESTED`)<br>커밋 직후(`afterCommit`) 모의 은행 `POST /transfers` 비동기 실행 |
| **3-5** | `finance.park` | 이체 완료 및 은행 기록 확인<br>`GET /api/transfers/{transferNo}` | `transferStatus = "DONE"`, `approvedBy = "finance.park"`<br>모의 은행 DB에 해당 `transferNo` 1건만 `DONE`으로 저장 확인 |
| **3-6** | `finance.park` | **중복 승인 및 멱등 처리 확인**<br>① 동일 `Idempotency-Key: park-approve-01` 재호출<br>② 새 `Idempotency-Key: park-approve-02` 호출 | ① 최초 `202 Accepted` 응답을 그대로 멱등 재생 (은행 중복 요청 없음)<br>② 이미 승인된 건이므로 `409 Conflict`, `code = "TRANSFER_NOT_APPROVABLE"` 반환 |

---

## 4. 장애 시나리오 6종 실행 및 복구 절차

*(제어판 API는 Nginx `/sim/**` Basic Auth 필수; 시연 UI `/admin/simulator` 또는 `curl` 사용)*

| 시나리오 | 장애 주입 요청 | 검증 동작 및 예상 결과 | 복구 방법 |
| --- | --- | --- | --- |
| **1. `DUPLICATE`** (중복 카드 거래 수집 방지) | `POST /sim/card/mode`<br>`{"mode":"DUPLICATE"}` | `POST /api/admin/card-transactions/collect` 반복 실행 → `mock-card`가 중복 건 반환해도 백엔드 `savedCount = 0`, `duplicateCount > 0`으로 중복 적재 차단 | `POST /sim/card/mode`<br>`{"mode":"NORMAL"}` |
| **2. `WRONG_BILL`** (청구 금액 불일치 감지) | `POST /sim/card/mode`<br>`{"mode":"WRONG_BILL","diffAmount":10000,"cardCompanyCode":"C01"}` | `POST /api/closings/2026-11/runs` 재실행 → `GET /api/reconciliations/card-bills?month=2026-11`에서 청구 금액 `+10,000원` 차이 및 `MISMATCH` 감지 | `POST /sim/card/mode`<br>`{"mode":"NORMAL"}` 후 마감 재실행 |
| **3. `DELAY`** (은행 응답 지연 처리) | `POST /sim/bank/mode`<br>`{"mode":"DELAY","delayMillis":2000}` | 이체 승인 시 설정 시간(약 2초) 지연 후 타임아웃 이내이면 정상 `DONE` 응답 확인 | `POST /sim/bank/mode`<br>`{"mode":"NORMAL"}` |
| **4. `NO_RESPONSE`** (응답 불명 및 재조회 복구) | `POST /sim/bank/mode`<br>`{"mode":"NO_RESPONSE","delayMillis":3000}` | 이체 승인 시 클라이언트 타임아웃으로 `UNKNOWN` 전환, 모의 은행 DB에는 실제 이체 완료 저장 → `NORMAL` 복구 후 `POST /api/transfers/{transferNo}/inquiry` 재조회로 `DONE` 복구 | `POST /sim/bank/mode`<br>`{"mode":"NORMAL"}` 후 수동 재조회 실행 |
| **5. `BANK_RECORD_DIFF`** (은행 이체 대사 불일치 감지) | `POST /sim/bank/mode`<br>`{"mode":"BANK_RECORD_DIFF","diffAmount":5000,"transferNo":"<이체번호>"}` | `POST /api/reconciliations/bank-transfers?date=YYYY-MM-DD` 실행 → 모의 은행 이체 내역 금액 `+5,000원` 변조 및 대사 `mismatchCount >= 1` 감지 | `POST /sim/bank/mode`<br>`{"mode":"NORMAL"}` 후 은행 이체 대사 재실행 |
| **6. `ERP FAILURE`** (ERP 장애 및 복구 재전송) | `POST /sim/erp/mode`<br>`{"mode":"FAILURE"}` | `POST /journals` 호출 시 `503 ERP_UNAVAILABLE` 반환(미저장) → `NORMAL` 복구 후 재전송 성공 및 `GET /sim/erp/journals`로 `requestCount` 확인 *(※ 백엔드 아웃박스 연동은 팀원 PR 병합 후 추가 검증)* | `POST /sim/erp/mode`<br>`{"mode":"NORMAL"}` |

---

## 5. 시연 데이터 관리 (기준점 백업 → 리허설 → 원복 절차)

발표 리허설 전 깨끗한 시연 시작 상태를 백업해 두고, 리허설 종료 후 단 몇 분 안에 시작점으로 정확히 원복하는 표준 절차입니다.

> 로컬 환경에서 실행할 때는 `USE_PROD_COMPOSE=false`를 앞에 붙입니다. Staging/운영 서버에서는 생략합니다(기본값 `true`).

### 5-1. 전체 8개 서비스 초기 상태 확인
```bash
./infra/scripts/healthcheck-diagnose.sh --verbose
```

### 5-2. 모의 서버 `NORMAL` 초기화 및 시연 시작 데이터 준비
```bash
export BASE_URL="https://<YOUR_DOMAIN>"   # 로컬은 https://localhost:18443
export SIM_AUTH="simadmin:<SIM_BASIC_AUTH_PASSWORD>"

curl -ksS -u "$SIM_AUTH" -X POST "$BASE_URL/sim/card/mode" -H "Content-Type: application/json" -d '{"mode":"NORMAL"}'
curl -ksS -u "$SIM_AUTH" -X POST "$BASE_URL/sim/bank/mode" -H "Content-Type: application/json" -d '{"mode":"NORMAL"}'
curl -ksS -u "$SIM_AUTH" -X POST "$BASE_URL/sim/erp/mode"  -H "Content-Type: application/json" -d '{"mode":"NORMAL"}'
```
- 시연 시작 시점에 필요한 사전 데이터(예: 11월 기초 카드 승인 건 등)를 이 단계에서 준비합니다.

### 5-3. 시작점 Oracle · PostgreSQL 백업 (`backup-db.sh`)
```bash
# --retention-days 0 으로 설정해 시연 기준점 백업이 자동 삭제되지 않도록 보관
./infra/scripts/backup-db.sh \
  --backup-dir /var/backups/card-settlement/demo-baseline \
  --retention-days 0

ls -lh /var/backups/card-settlement/demo-baseline
```
> 생성 파일: `postgres_<YYYYMMDD_HHMMSS>.sql.gz`(+`.sha256`, `mock_card`/`mock_bank`/`mock_erp` 전체 포함), `oracle_data_<YYYYMMDD_HHMMSS>.tar.gz`(+`.sha256`).

### 5-4. 전체 리허설 실행
- 2절(정상 시나리오), 3절(이체 2인 승인), 4절(장애 6종)을 실제 브라우저와 API로 리허설합니다.

### 5-5. 백업 체크섬 검증
```bash
cd /var/backups/card-settlement/demo-baseline
sha256sum -c postgres_<TS>.sql.gz.sha256
sha256sum -c oracle_data_<TS>.tar.gz.sha256
# macOS 로컬일 경우: shasum -a 256 -c <파일명>.sha256
```

### 5-6. 시연 시작점으로 데이터 복구 (`restore-db.sh`)
```bash
cd /opt/corporate-card-settlement
./infra/scripts/restore-db.sh --confirm \
  --postgres-backup /var/backups/card-settlement/demo-baseline/postgres_<TS>.sql.gz \
  --oracle-backup   /var/backups/card-settlement/demo-baseline/oracle_data_<TS>.tar.gz
```
> `restore-db.sh`는 내부적으로 `.sha256` 무결성을 재검증한 뒤 `mock_card`, `mock_bank`, `mock_erp` 연결을 안전하게 종료하고 복원하며, 기존 Docker 볼륨을 삭제하지 않습니다.

### 5-7. 서비스 재기동 및 헬스체크
```bash
# 복구 직후 모의 서버 및 백엔드 재기동 (모의 서버는 재시작 시 자동 NORMAL 초기화)
docker compose -f docker-compose.yml -f docker-compose.prod.yml restart mock-card mock-bank mock-erp backend
./infra/scripts/healthcheck-diagnose.sh --verbose
```

### 5-8. 시연 시작 상태 복구 검증
```bash
# 1) 모의 서버 3곳 모두 NORMAL 확인
curl -ksS -u "$SIM_AUTH" "$BASE_URL/sim/card/mode"
curl -ksS -u "$SIM_AUTH" "$BASE_URL/sim/bank/mode"
curl -ksS -u "$SIM_AUTH" "$BASE_URL/sim/erp/mode"

# 2) 리허설 중 생성된 이체/전표가 시작점 상태로 원복되었는지 확인
curl -ksS -u "$SIM_AUTH" "$BASE_URL/sim/erp/journals"
```

### 비상 복구 절차 (발표 중 장애 모드 잔존 시)
- `docker compose -f docker-compose.yml -f docker-compose.prod.yml restart mock-card mock-bank mock-erp` 실행 시(`ApplicationReadyEvent`) 3개 모의 서버가 즉시 `NORMAL` 모드로 초기화됩니다. (데이터 볼륨 유지, **절대 `down -v` 금지**)

---

## 6. 12월 11일 발표 전 전체 E2E 테스트 체크리스트

- [ ] **인프라·보안**: 8개 컨테이너 healthy (`healthcheck-diagnose.sh --verbose` 통과), Nginx `80/443` 외 포트 비노출, `/sim/**` Basic Auth 적용, 외부 `/journals`·`/transactions`·`/transfers`·`/actuator/**` `403` 차단
- [ ] **인증·내부 통제**: JWT 로그인, 5회 실패 잠금 및 관리자 해제(`admin`), 사용자 감사 이력 조회 확인
- [ ] **정상 정산 흐름**: 카드 승인(`C01-0000000007`) → 거래 수집 → `kim.employee` 결의 제출 → `kim.manager` 승인(예산 통제·전표 생성) → `finance.lee` `2026-11` 월 마감·청구 대사(`CLOSED`)
- [ ] **이체 2인 승인**: `finance.lee` 등록(`PENDING`, 은행 미전송) → 본인 승인 `403` 차단 → `finance.park` 승인(`202` → `DONE`) → 동일 키 멱등 재생 & 다른 키 `409` 차단 → 은행 이체 대사(`mismatchCount=0`)
- [ ] **장애 6종 및 복구**: `DUPLICATE`, `WRONG_BILL`, `DELAY`, `NO_RESPONSE`(재조회 복구), `BANK_RECORD_DIFF`, `ERP FAILURE`(복구 후 재전송·`requestCount` 확인)
- [ ] **ERP 아웃박스 실연동** *(백엔드 PR 병합 후)*: 결의 승인→아웃박스→ERP 수신, `FAILURE` 시 승인 성공/전송 실패, `NORMAL` 복구 자동 재전송, 반대 분개 ERP 전송
- [ ] **백업·복구 리허설**: 기준점 `backup-db.sh` 생성 → 체크섬 확인 → 리허설 → `restore-db.sh --confirm` 원복 → 시작 상태 일치 확인
