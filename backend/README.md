# backend

법인카드 정산·지급 시스템의 메인 서버. 카드 내역 수신, 지출결의와 결재, 전표, 월 마감 배치, 대사, 카드 대금 이체, 예산 통제, ERP 전송을 처리함.
시스템 전체 소개와 전체 실행 방법은 [루트 README](../README.md), 화면은 [frontend README](../frontend/README.md), 실행 환경과 배포는 [infra README](../infra/README.md) 참고.

| 구분 | 기술 |
|---|---|
| 언어, 빌드 | Java 17, Gradle |
| 프레임워크 | Spring Boot 3.5(Web, Security, Batch, Validation, Actuator) |
| 데이터 접근 | MyBatis, Oracle Database 23ai Free, Flyway |
| 인증 | JWT(JJWT 라이브러리) |
| 테스트 | JUnit 5, Testcontainers, MockMvc, Mockito |

JDK 17 이상과 Docker가 필요함. Docker는 로컬 DB와 모의 서버 실행, Testcontainers 테스트에 사용.

## 패키지 구조

업무 단위로 패키지를 나누고, 패키지 안은 `controller`, `service`, `mapper`, `dto`, `domain` 계층으로 구성. SQL은 `src/main/resources/mapper/{업무}/` 아래 MyBatis XML에 작성.

| 패키지 | 역할 |
|---|---|
| `auth` | 로그인, JWT 발급과 검증, 보안 설정(`auth/security`) |
| `admin` | 사용자 목록, 권한 변경, 부서장 지정, 계정 잠금 해제, 감사 이력 |
| `home` | 권한별 홈 요약 |
| `department`, `account` | 부서, 계정과목 조회 |
| `card` | 카드사 승인·취소 내역 수신, 본인 카드 내역 조회 |
| `claim` | 지출결의 작성, 수정, 상신, 삭제, 조회 |
| `approval` | 결의 승인과 반려, 결재함 |
| `ledger` | 전표와 분개 생성, 카드 취소 시 반대 분개 |
| `budget` | 부서 예산 조회, 예산 이동, 승인 시 예산 차감과 복원 |
| `closing` | 월 마감 배치와 부서 배부(`closing/batch`에 Spring Batch Job 구성) |
| `recon` | 카드사 청구 대사, 은행 이체 대사 |
| `transfer` | 카드 대금 이체 등록, 승인, 은행 요청, 재조회 |
| `erp` | ERP 아웃박스 전송 |
| `common` | 멱등 처리(`idempotency`), 외부 호출(`external`), 오류 응답(`error`), traceId(`trace`), Clock과 스케줄링 설정(`config`), 마이그레이션 진입점(`db`) |

## 핵심 코드와 테스트

루트 README의 핵심 구현을 코드에서 확인할 때 볼 위치. 테스트 이름(`@DisplayName`)에 검증 상황과 기대 결과를 적어 두었고, 보호 장치를 뺀 비교 테스트는 이름에 '보호 장치'가 들어감.

| 내용 | 코드 | 테스트 |
|---|---|---|
| 이체 응답 불명 처리, 재조회 | [`TransferProcessingService`](src/main/java/com/cardsettlement/transfer/service/TransferProcessingService.java) | [`TransferInquiryTest`](src/test/java/com/cardsettlement/transfer/service/TransferInquiryTest.java), [`TransferMockBankTest`](src/test/java/com/cardsettlement/transfer/service/TransferMockBankTest.java) |
| 이체 2인 승인 | [`TransferService`](src/main/java/com/cardsettlement/transfer/service/TransferService.java) | [`TransferApprovalTest`](src/test/java/com/cardsettlement/transfer/service/TransferApprovalTest.java) |
| 결의 승인(전표, 예산 차감, 아웃박스를 한 트랜잭션으로) | [`ClaimApprovalService`](src/main/java/com/cardsettlement/approval/service/ClaimApprovalService.java) | [`ClaimApprovalServiceTest`](src/test/java/com/cardsettlement/approval/service/ClaimApprovalServiceTest.java) |
| 예산 통제와 예산 이동 | [`BudgetControlService`](src/main/java/com/cardsettlement/budget/service/BudgetControlService.java), [`BudgetTransferService`](src/main/java/com/cardsettlement/budget/service/BudgetTransferService.java) | [`BudgetControlTest`](src/test/java/com/cardsettlement/budget/service/BudgetControlTest.java), [`BudgetTransferTest`](src/test/java/com/cardsettlement/budget/service/BudgetTransferTest.java) |
| 월 마감 배치 | [`MonthlyClosingJobConfig`](src/main/java/com/cardsettlement/closing/batch/MonthlyClosingJobConfig.java), [`MonthlyClosingService`](src/main/java/com/cardsettlement/closing/service/MonthlyClosingService.java) | [`MonthlyClosingServiceTest`](src/test/java/com/cardsettlement/closing/service/MonthlyClosingServiceTest.java), [`ClosingBatchPerformanceTest`](src/test/java/com/cardsettlement/closing/service/ClosingBatchPerformanceTest.java) |
| 카드사 청구 대사 | [`CardBillReconService`](src/main/java/com/cardsettlement/recon/service/CardBillReconService.java), [`CardBillMatcher`](src/main/java/com/cardsettlement/recon/service/CardBillMatcher.java) | [`CardBillReconMockCardTest`](src/test/java/com/cardsettlement/recon/service/CardBillReconMockCardTest.java), [`CardBillMatcherTest`](src/test/java/com/cardsettlement/recon/service/CardBillMatcherTest.java) |
| 카드 내역 수신과 중복 제거 | [`CardTransactionCollectService`](src/main/java/com/cardsettlement/card/service/CardTransactionCollectService.java) | [`CardTransactionCollectMockCardTest`](src/test/java/com/cardsettlement/card/service/CardTransactionCollectMockCardTest.java) |
| ERP 아웃박스 | [`ErpOutboxService`](src/main/java/com/cardsettlement/erp/service/ErpOutboxService.java), [`ErpSendService`](src/main/java/com/cardsettlement/erp/service/ErpSendService.java) | [`ErpOutboxTest`](src/test/java/com/cardsettlement/erp/service/ErpOutboxTest.java), [`ErpOutboxMockErpTest`](src/test/java/com/cardsettlement/erp/service/ErpOutboxMockErpTest.java) |
| 멱등 처리 | [`IdempotencyExecutor`](src/main/java/com/cardsettlement/common/idempotency/IdempotencyExecutor.java) | [`IdempotencyExecutorTest`](src/test/java/com/cardsettlement/common/idempotency/IdempotencyExecutorTest.java) |
| 기록 테이블 권한 제한 | [`V2__grant_app_account.sql`](src/main/resources/db/migration/V2__grant_app_account.sql) | [`AppAccountPrivilegeTest`](src/test/java/com/cardsettlement/common/schema/AppAccountPrivilegeTest.java) |

## 로컬 실행

전체 시스템은 루트에서 `docker compose up -d --build`로 실행. 아래는 IDE에서 메인 서버만 띄워 개발하거나 디버깅하는 방법.

1. 루트에서 `.env`를 만들고 DB와 모의 서버만 실행

   ```bash
   cp .env.example .env    # change_me_로 시작하는 값을 바꿈
   docker compose up -d --build oracle-db postgres-db mock-card mock-bank mock-erp
   ```

2. 마이그레이션 실행(스키마 계정 `CCS_OWNER`로 V1~V10 적용, Oracle 준비가 끝날 때까지 기다린 뒤 실행됨)

   ```bash
   docker compose run --build --rm db-migrate
   ```

3. `.env`의 값을 환경변수로 넣고 서버 실행

   ```bash
   cd backend
   export DB_APP_PASSWORD=<.env의 DB_APP_PASSWORD>
   export JWT_SECRET=<.env의 JWT_SECRET>
   ./gradlew bootRun
   ```

   Windows PowerShell은 `$env:DB_APP_PASSWORD="..."`, `$env:JWT_SECRET="..."` 입력 후 `.\gradlew.bat bootRun`

   전체 실행으로 `backend` 컨테이너가 이미 떠 있으면 8080 포트가 겹치므로 먼저 `docker compose stop backend`

4. 로그인으로 동작 확인(초기 계정 비밀번호는 모두 `password1234`)

   ```bash
   curl -X POST http://localhost:8080/api/auth/login \
     -H "Content-Type: application/json" \
     -d '{"loginId":"kim.employee","password":"password1234"}'
   ```

   응답의 `accessToken`을 다른 API 호출 때 `Authorization: Bearer {token}`으로 보냄

5. 화면까지 확인하려면 [frontend README](../frontend/README.md#로컬에서-실제-서버에-연결)의 3단계처럼 `VITE_USE_MOCK=false`로 `npm run dev`를 실행. 개발 서버 프록시가 `/api`를 `localhost:8080`으로 넘김

- 서버 주소는 `http://localhost:8080`, 헬스체크는 `GET /actuator/health`(nginx를 거치는 외부 요청에는 403)
- DB와 모의 서버 주소의 기본값이 `localhost`라 Compose가 연 로컬 포트로 바로 연결됨
- 빌드는 `./gradlew build`. 테스트까지 실행하므로 Docker와 모의 서버 이미지가 필요함([테스트](#테스트) 참고)
- 배포 이미지는 `backend/Dockerfile`에서 `bootJar`로 생성하고, `db-migrate`도 같은 이미지로 실행됨
- `db-migrate` 실패, 포트 충돌 등 실행 환경 문제는 [infra README](../infra/README.md#문제-해결) 참고

### 환경변수

| 이름 | 설명 | 기본값 |
|---|---|---|
| `DB_APP_PASSWORD` | 앱 접속 계정 비밀번호 | 없음(필수) |
| `JWT_SECRET` | JWT 서명 키(32바이트 이상) | 없음(필수) |
| `DB_URL` | Oracle 접속 주소 | `jdbc:oracle:thin:@//localhost:1521/FREEPDB1` |
| `DB_APP_USER` | 앱 접속 계정 | `CCS_APP` |
| `MOCK_CARD_URL` | 모의 카드사 주소 | `http://localhost:8081` |
| `MOCK_BANK_URL` | 모의 은행 주소 | `http://localhost:8082` |
| `MOCK_ERP_URL` | 모의 ERP 주소 | `http://localhost:8083` |
| `TRANSFER_WITHDRAW_BANK_CODE` | 카드 대금 출금 은행 코드 | `999` |
| `TRANSFER_WITHDRAW_ACCOUNT_NO` | 카드 대금 출금 계좌 | `100-000-000001` |

## DB와 마이그레이션

- 계정을 둘로 나눔. `CCS_OWNER`는 스키마 소유와 마이그레이션 전용이고, 앱은 `CCS_APP`으로 접속해 접속 시 `CURRENT_SCHEMA`를 `CCS_OWNER`로 지정. 두 계정은 Oracle 볼륨을 처음 만들 때 infra 초기화 스크립트가 생성([infra README](../infra/README.md#db-초기화와-계정))
- 전표, 분개, 결재 이력, 카드 내역, 배부 결과, 청구 내역, 대사 결과, 이체 이력, 예산 사용 이력, 감사 이력 등 기록 테이블은 `CCS_APP`에 SELECT, INSERT 권한만 있음. 앱 코드에서 UPDATE, DELETE하면 DB가 거부
- 앱은 기동 시 마이그레이션하지 않음(`spring.flyway.enabled=false`). 배포 단계의 `db-migrate` 컨테이너가 `common.db.DbMigration`을 실행
- 이미 적용된 마이그레이션 파일은 수정하지 않고 다음 버전 파일을 추가

| 버전 | 내용 |
|---|---|
| V1 | 업무 테이블 생성 |
| V2 | 앱 계정 권한 부여 |
| V3 | 계정과목, 카드사 기준 정보 |
| V4 | Spring Batch 메타 테이블 |
| V5 | 부서, 사용자, 권한, 법인카드 초기 데이터 |
| V6 | 작성 중인 결의 삭제 권한 |
| V7 | 부서 월 예산 초기 데이터 |
| V8 | 로그인 실패 잠금 컬럼, 사용자 감사 이력 테이블 |
| V9 | 이체 2인 승인(승인자 컬럼, 등록자 ≠ 승인자 CHECK, 컬럼 단위 UPDATE 권한) |
| V10 | 예산 통제(예산 사용액 컬럼, 예산 사용 이력 테이블) |

## API 공통 규칙

- 로그인(`POST /api/auth/login`)으로 받은 `accessToken`을 `Authorization: Bearer {token}` 헤더로 전송. 토큰 유효 시간은 2시간
- 권한은 `EMPLOYEE`, `APPROVER`, `FINANCE`, `ADMIN`. 부서장은 요청마다 조직도를 확인해 `APPROVER`를 부여하므로 권한 변경이 다음 요청부터 반영
- 결의 생성과 상신, 이체 등록과 승인, 예산 이동은 `Idempotency-Key` 헤더 필수. 같은 키 재요청은 처음 응답을 그대로 돌려주고, 같은 키에 다른 본문이 오면 409(`IDEMPOTENCY_KEY_REUSED`)
- 오류 응답은 `{code, message, fieldErrors, traceId}` 형식. 오류 코드는 `common/error/ErrorCode`에서 관리
- 엔드포인트 38개 목록은 루트 README의 '메인 서버 API 목록'에 있음
- 모든 응답에 `X-Trace-Id` 헤더를 붙이고, 같은 값을 로그(`[traceId]`)와 외부 기관 호출 헤더에도 남김

## 상태값

| 대상 | 상태 |
|---|---|
| 지출결의 | `DRAFT` 작성 중 → `SUBMITTED` 결재 대기 → `APPROVED` 승인 또는 `REJECTED` 반려. 반려된 결의를 수정하면 `DRAFT`로 돌아가 재상신 |
| 월 마감 | `CLOSING` 마감 중 → `CONFIRMED` 확정 또는 `MISMATCH` 불일치. 불일치는 다시 마감 가능. 실행 기록이 없는 달은 조회 시 `OPEN` |
| 카드 대금 이체 | `PENDING` 승인 대기 → `REQUESTED` 은행 요청 → `DONE` 완료, `FAILED` 실패, `PROCESSING` 처리 중, `MANUAL_CHECK` 수동 확인 |
| ERP 전송 | `PENDING` 전송 대기 → `SENT` 전송 완료, 실패 시 `RETRY_WAIT` 재시도 대기 |
| 대사 차이 | `AMOUNT_DIFF` 금액 차이, `COUNT_DIFF` 건수 차이, `STATUS_DIFF` 상태 차이, `ONLY_OURS` 회사 기록에만 있음, `ONLY_EXTERNAL` 외부 기관 기록에만 있음 |

## 개발 규칙

- 외부 기관 호출은 `ExternalCallClient`로만 하고, DB 트랜잭션 밖에서 실행. 이체는 승인을 커밋한 뒤 호출하고, 카드 수신은 조회를 모두 마친 뒤 저장
- 외부 호출은 연결 2초, 응답 3초 제한. 응답이 없으면 실패가 아니라 결과 모름으로 처리
- 행 잠금 순서는 결의 행 → 전표 테이블 → 예산 행(부서 코드 오름차순). 예산 행은 `FOR UPDATE WAIT 2`로 잠그고 대기 초과 시 `LOCK_TIMEOUT`(409)
- 이체, ERP 전송처럼 여러 곳에서 바꿀 수 있는 상태는 이전 상태를 조건으로 UPDATE하고, 갱신 건수로 반영 여부를 판단
- 기록 테이블은 고치지 않고 새 행을 추가. 전표 정정은 반대 분개로, 상태 변화는 이력 행으로 남김
- 금액은 원 단위 정수로 다루고, 현재 시각은 주입한 `Clock`(Asia/Seoul)으로만 얻음. 테스트에서 시각을 옮겨 검증할 수 있게 하려는 것
- 새 오류는 `ErrorCode`에 추가하고, 메시지는 사용자에게 보여 줄 문구로 작성

## 주기 작업

| 작업 | 주기 | 끄는 설정 |
|---|---|---|
| 카드 내역 수신 | 5분(마지막 수신 시각보다 5분 앞부터 조회) | `card.collect.schedule-enabled=false` |
| 이체 재조회 | 5초마다 확인. 이체별로 30초 간격 최대 5회 재조회하고, 요청 상태로 1분 넘게 남은 이체는 처리 중으로 돌림 | `transfer.inquiry.schedule-enabled=false` |
| ERP 전송 | 10초(실패 시 30초부터 최대 10분 간격 재시도) | `erp.outbox.schedule-enabled=false` |
| 은행 이체 대사 | 매일 09시, 전날 이체 대상 | `recon.bank-transfer.schedule-enabled=false` |
| 중단된 마감 재시작 | 서버 기동 시 | `closing.resume-on-startup=false` |
| 요청 상태로 남은 이체 복구 | 서버 기동 시 | `transfer.recover-on-startup=false` |

## 테스트

```bash
# 모의 서버 이미지가 필요함(루트에서 전체 실행을 했다면 이미 있음)
docker build -t card-settlement/mock-card:local ../mock-card
docker build -t card-settlement/mock-bank:local ../mock-bank
docker build -t card-settlement/mock-erp:local ../mock-erp

./gradlew test                                  # 전체
./gradlew test --tests "*TransferMockBankTest"  # 클래스 하나
./gradlew performanceTest                       # 월 마감 10만 건 처리 시간 측정(-Pperf.entries=N)
```

| 지원 클래스(`support/`) | 역할 |
|---|---|
| `OracleTestSupport` | Oracle 컨테이너 하나를 전체 테스트가 공유. 배포와 같은 `DbMigration`으로 스키마를 만들고 앱은 `CCS_APP`으로 접속 |
| `MockServerTestSupport` | 모의 카드사, 은행, ERP 컨테이너를 띄우고 `/sim/mode`로 장애 모드 전환 |
| `TransferTestSupport` | 이체 테스트 공통 설정. 은행 대역 서버를 네트워크 너머에 두고 실제 HTTP로 호출 |
| `FakeBankServer`, `FakeCardBillServer`, `FakeErpServer` | 요청 유실, 처리 후 500 등 모의 서버에 없는 장애를 재현하는 테스트용 대역 서버 |
| `TestClock` | 테스트에서 현재 시각을 옮기는 Clock |

- 테스트 메서드에 `@Transactional`을 붙이지 않음. 끝나면 롤백되는 테스트 트랜잭션 대신 실제 커밋, 락, UNIQUE 제약으로 검증
- 테스트 중에는 주기 작업과 기동 시 복구를 끄고, 테스트가 시각을 옮겨 직접 호출함
- Oracle 테스트에서는 마감 청크 크기를 2로 낮춰, 적은 데이터로도 여러 청크와 청크 사이 중단을 검증
- 모의 서버 이미지가 없으면 대외 연동 테스트는 건너뛰지 않고 빌드 명령을 안내하며 실패함. CI(`backend-ci`)도 모의 서버 이미지 3개를 먼저 빌드한 뒤 `./gradlew build`를 실행

## 알아 둘 점

- 결의 승인 때 예산은 전표의 귀속월 기준으로 차감함. 귀속월은 카드 사용 월이고, 그 달 마감이 이미 확정됐으면 확정된 장부를 바꾸지 않도록 다음 달로 넘김(마감 중이면 `CLOSING_IN_PROGRESS`)
- 시연 데이터(V7)의 부서 예산은 2026년 11월, 12월분. 예산이 없는 귀속월의 결의는 승인 시 `BUDGET_NOT_ALLOCATED`(409)가 나므로, 다른 달을 시연하려면 해당 월 예산을 먼저 넣음

  루트에서 `docker compose exec oracle-db sqlplus CCS_OWNER@//localhost:1521/FREEPDB1`로 접속(비밀번호는 `.env`의 `DB_OWNER_PASSWORD`를 입력)한 뒤 실행

  ```sql
  -- 2027년 1월 예산을 2026년 12월과 같은 금액으로 추가하는 예시
  INSERT INTO department_budget (department_code, budget_month, budget_amount, balance_amount, created_by, updated_by)
  SELECT department_code, '202701', budget_amount, budget_amount, 'SYSTEM', 'SYSTEM'
    FROM department_budget WHERE budget_month = '202612';
  COMMIT;
  ```

- 월 마감은 끝난 달만 실행할 수 있고(`INVALID_CLOSING_MONTH`), 이체는 마감이 확정된 달만 등록할 수 있음(`CLOSING_NOT_CONFIRMED`)
- 돈과 장부에 영향을 주는 경로(카드 수신, 결재, 전표, 마감, 대사, 이체, 예산, ERP, 멱등 처리, 외부 호출, 해당 매퍼, 마이그레이션)는 [CODEOWNERS](../.github/CODEOWNERS)와 develop 룰셋에 따라 PR 작성자가 아닌 다른 백엔드 개발자가 승인해야 merge됨
