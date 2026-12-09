# 법인카드 정산 시스템 E2E 검증 및 발표 시연 시나리오 가이드

이 문서는 전체 정산 업무(정상 시나리오 + 5개 장애 시나리오)의 실행 순서, 예상 결과, 사용할 초기 계정·법인카드, 장애 복구 방법을 정리한 발표 시연용 런북입니다.

---

## 1. 시연용 초기 계정 및 법인카드 (`V5__insert_initial_data.sql` / `mock-card V4` 기준)

> 공통 초기 비밀번호: `password1234` (외부 공개 서버 배포 전 반드시 보안 대책 적용 — [infra/DEPLOYMENT_CD.md](./DEPLOYMENT_CD.md) 7절 참고)

| 역할 | 로그인 ID | 성명 | 소속 | 시연 담당 단계 |
| --- | --- | --- | --- | --- |
| **시스템관리자 (`ADMIN`)** | `admin` | 시스템관리자 | 경영지원본부 | 카드 거래 즉시 수집 (`/api/admin/**`), 시연 제어판 |
| **일반직원 (`EMPLOYEE`)** | `kim.employee` | 김직원 | 영업1팀 | 카드 사용·결의 작성 및 제출 |
| **부서 결재자 (`APPROVER`)** | `kim.manager` | 김팀장 | 영업1팀 | 결의 승인/반려 |
| **재무담당 (`FINANCE`)** | `finance.lee` | 이재무 | 재무팀 | 월 마감, 청구 대사, 은행 이체, 이체 대사 |

### 시연 권장 법인카드 (Oracle `V5` · `mock-card V4` 동기화 완료)
- **카드사 A (`C01`) — 김직원 카드**: `cardRefNo = C01-0000000007`, 뒷자리 `1007`, 소지자 `김직원`
- **카드사 A (`C01`) — 김팀장 카드**: `cardRefNo = C01-0000000001`, 뒷자리 `1001`, 소지자 `김팀장`
- **카드사 B (`C02`) — 이재무 카드**: `cardRefNo = C02-0000000001`, 뒷자리 `2001`, 소지자 `이재무`

> **주의 (월 마감 제약)**: `MonthlyClosingService`는 **종료된 과거 월만 마감**을 허용합니다(`!closingMonth.isBefore(YearMonth.now())` 시 `400 INVALID_CLOSING_MONTH`). 따라서 2026년 12월 시연 시 마감·청구 대사 대상 월은 **`2026-11`**을 사용합니다.

---

## 2. 정상 시나리오 실행 순서

| 단계 | 실행 주체 / 경로 | 실행 내용 | 예상 결과 |
| :---: | --- | --- | --- |
| **1** | 제어판 (`/sim/card/transactions`, Basic Auth) | `C01-0000000007`(김직원) 55,000원 승인 거래 발생 | `201 Created`, `approvalNo`(예: `APP00000001`) 발급 |
| **2** | `admin` (`POST /api/admin/card-transactions/collect`) | 백엔드 카드 거래 즉시 수집 실행 | `200 OK`, `receivedCount >= 1`, `savedCount >= 1`, `duplicateCount = 0` |
| **3** | `kim.employee` (`/my/claims/new`) | 수집된 카드 거래 선택 후 결의 작성 및 제출 | 결의 상태 `SUBMITTED` *(※ 백엔드 결의 REST API 병합 후 연동)* |
| **4** | `kim.manager` (`/approvals`) | 부서 결재함에서 결의 승인 | 결의 `APPROVED` 및 자동 분개 전표 생성 *(※ 백엔드 결재 REST API 병합 후 연동)* |
| **5** | `finance.lee` (`POST /api/closings/2026-11/runs`) | 종료 월(`2026-11`) 월 마감 배치 실행 및 `GET /api/closings/2026-11` 폴링 | `202 Accepted` → 배부 + 카드사 청구 대사 완료 (`CLOSED` 또는 `MISMATCH`) |
| **6** | `finance.lee` (`GET /api/reconciliations/card-bills?month=2026-11`) | 카드사 청구 대사 결과 확인 | 정상 시 `mismatchCount = 0`, 마감 상태 `CLOSED` 확정 |
| **7** | `finance.lee` (`/finance/transfers`, `GET /api/transfers/preview?month=2026-11`) | 마감 확정 월 대상 이체 미리보기 및 이체 실행 | 마감 미확정 시 `409 CLOSING_NOT_CONFIRMED`, 확정 시 이체 실행 및 `DONE` *(※ `POST /api/transfers` 병합 후 실행)* |
| **8** | `finance.lee` (`POST /api/reconciliations/bank-transfers?date=YYYY-MM-DD`) | 일자별 은행 이체 대사 실행 | `200 OK`, `mismatchCount = 0`, 정산 완료 |

---

## 3. 장애 시나리오 5종 실행 및 복구 절차

*(제어판 API는 Nginx `/sim/**` Basic Auth 필수; 시연 UI `/admin/simulator` 또는 `curl` 사용)*

| 시나리오 | 장애 주입 요청 | 검증 동작 및 예상 결과 | 복구 방법 |
| --- | --- | --- | --- |
| **1. `DUPLICATE`** (중복 카드 거래 수집 방지) | `POST /sim/card/mode`<br>`{"mode":"DUPLICATE"}` | `POST /api/admin/card-transactions/collect` 반복 실행 → `mock-card`가 중복 건 반환해도 백엔드 `savedCount = 0`, `duplicateCount > 0`으로 중복 적재 차단 | `POST /sim/card/mode`<br>`{"mode":"NORMAL"}` |
| **2. `WRONG_BILL`** (청구 금액 불일치 감지) | `POST /sim/card/mode`<br>`{"mode":"WRONG_BILL","diffAmount":10000,"cardCompanyCode":"C01"}` | `POST /api/closings/2026-11/runs` 재실행 → `GET /api/reconciliations/card-bills?month=2026-11`에서 청구 금액 `+10,000원` 차이 및 `MISMATCH` 감지 | `POST /sim/card/mode`<br>`{"mode":"NORMAL"}` 후 마감 재실행 |
| **3. `DELAY`** (은행 응답 지연 처리) | `POST /sim/bank/mode`<br>`{"mode":"DELAY","delayMillis":2000}` | 은행 이체 요청 시 설정 시간(약 2초) 지연 후 타임아웃 이내이면 정상 `DONE` 응답 확인 | `POST /sim/bank/mode`<br>`{"mode":"NORMAL"}` |
| **4. `NO_RESPONSE`** (응답 불명 및 재조회 복구) | `POST /sim/bank/mode`<br>`{"mode":"NO_RESPONSE","delayMillis":3000}` | 이체 요청 시 클라이언트 타임아웃으로 응답 불명(`UNKNOWN`) 전환, 모의 은행 DB에는 실제 이체 완료 저장 → `NORMAL` 복구 후 `POST /api/transfers/{transferNo}/inquiry` 재조회로 `DONE` 복구 | `POST /sim/bank/mode`<br>`{"mode":"NORMAL"}` 후 수동 재조회 실행 |
| **5. `BANK_RECORD_DIFF`** (은행 이체 대사 불일치 감지) | `POST /sim/bank/mode`<br>`{"mode":"BANK_RECORD_DIFF","diffAmount":5000,"transferNo":"<이체번호>"}` | `POST /api/reconciliations/bank-transfers?date=YYYY-MM-DD` 실행 → 모의 은행 이체 내역 금액 `+5,000원` 변조 및 대사 `mismatchCount >= 1` 감지 | `POST /sim/bank/mode`<br>`{"mode":"NORMAL"}` 후 은행 이체 대사 재실행 |
| **6. `ERP FAILURE`** (ERP 장애 및 복구 재전송) | `POST /sim/erp/mode`<br>`{"mode":"FAILURE"}` | `POST /journals` 호출 시 `503 ERP_UNAVAILABLE` 반환(미저장) → `NORMAL` 복구 후 재전송 성공 및 `GET /sim/erp/journals`로 `requestCount` 확인 | `POST /sim/erp/mode`<br>`{"mode":"NORMAL"}` |

### 비상 복구 절차 (시연 중 장애 모드 잔존 시)
1. **모의 서버 즉시 정상화**:
   ```bash
   curl -ksS -u "$SIM_AUTH" -X POST "$BASE_URL/sim/card/mode" -H "Content-Type: application/json" -d '{"mode":"NORMAL"}'
   curl -ksS -u "$SIM_AUTH" -X POST "$BASE_URL/sim/bank/mode" -H "Content-Type: application/json" -d '{"mode":"NORMAL"}'
   curl -ksS -u "$SIM_AUTH" -X POST "$BASE_URL/sim/erp/mode" -H "Content-Type: application/json" -d '{"mode":"NORMAL"}'
   ```
2. **컨테이너 재시작 초기화**: `mock-card`, `mock-bank`, `mock-erp`는 재시작 시(`ApplicationReadyEvent`) 자동으로 `NORMAL` 모드로 초기화되므로, `docker compose restart mock-card mock-bank mock-erp`로 즉시 복구할 수 있습니다. (데이터 볼륨은 유지되며 절대 `down -v`를 실행하지 않습니다.)
