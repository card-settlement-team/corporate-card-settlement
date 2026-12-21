# 법인카드 정산·지급 시스템

법인카드 승인 내역 수신부터 지출결의, 결재, 전표, 월 마감, 카드사 청구 대사, 카드 대금 이체, 이체 대사까지 처리하는 경비 정산 시스템.
카드사, 은행, ERP는 각자 서버와 DB를 가진 모의 서버로 만들고 네트워크로 연동함.

| 항목 | 내용 |
|---|---|
| 기간 | 2026-11-27 ~ 2026-12-17 (3주) |
| 인원 | 4명(백엔드 2, 프론트엔드 1, 인프라 1) |
| 과정 | 한경닷컴 IT교육센터 AI와 자바(Spring) 풀스택 과정 2차 팀 프로젝트 |
| 규모 | 기능 21개, REST API 38개, 업무 테이블 25개, PR 60개(개발 기간), 테스트 메서드 403개 |

## 개요

- 카드사 승인 내역에는 사용 일시, 가맹점, 금액만 있고 사용자, 용도, 확인자는 없음. 이를 채워 전표로 남기고 매월 카드사 청구서와 맞추는 일이 법인카드 정산
- 앞 단계가 맞지 않으면 다음 단계로 넘어가지 않게 함. 청구 대사가 어긋나면 마감을 확정할 수 없고, 확정된 달만 대금을 이체할 수 있음
- 카드사, 은행, ERP에 장애가 나도 대금이 두 번 나가거나 장부와 외부 기록의 금액, 건수가 어긋나지 않게 처리

### 업무 흐름

![업무 흐름](docs/images/business-flow.png)

### 사용자 권한

| 권한 | 주요 업무 |
|---|---|
| 직원 | 카드 사용 내역 확인, 용도와 계정과목 입력, 지출결의 상신 |
| 결재자(부서장) | 소속 부서원 결의 승인, 반려 |
| 재무 | 전표 조회, 월 마감, 대사, 카드 대금 이체 등록과 승인, 부서 예산 이동 |
| 관리자 | 사용자와 권한 관리, 잠긴 계정 해제, 감사 이력 조회, 외부 시스템 제어판 |

## 화면

<table>
  <tr>
    <td align="center" width="50%"><b>카드 사용 내역(직원)</b><br><img src="docs/images/card-transactions.png" alt="카드 사용 내역"></td>
    <td align="center" width="50%"><b>결재함(결재자)</b><br><img src="docs/images/approval.png" alt="결재함"></td>
  </tr>
  <tr>
    <td align="center"><b>월 마감 확정(재무)</b><br><img src="docs/images/closing.png" alt="월 마감"></td>
    <td align="center"><b>카드사 청구 대사 불일치(재무)</b><br><img src="docs/images/card-bill-recon-mismatch.png" alt="청구 대사 불일치"></td>
  </tr>
  <tr>
    <td align="center"><b>은행 무응답 시 이체 처리 중(재무)</b><br><img src="docs/images/transfer-processing.png" alt="이체 처리 중"></td>
    <td align="center"><b>은행 이체 대사(재무)</b><br><img src="docs/images/bank-transfer-recon.png" alt="이체 대사"></td>
  </tr>
  <tr>
    <td align="center"><b>부서 예산(재무)</b><br><img src="docs/images/budgets.png" alt="부서 예산"></td>
    <td align="center"><b>외부 시스템 제어판(관리자)</b><br><img src="docs/images/simulator.png" alt="외부 시스템 제어판"></td>
  </tr>
</table>

화면 데이터는 시연용 가상 회사 데이터.

## 시스템 구성

![시스템 구성도](docs/images/architecture.png)

- 배포 환경의 외부 공개 포트는 nginx 80, 443뿐. 메인 서버, 모의 서버, DB는 Docker 내부망에서만 통신(로컬에서도 127.0.0.1에만 바인딩)
- 모의 기관은 별도 컨테이너로 구성해 시간 초과와 무응답이 실제 네트워크에서 발생하도록 함. 장애 모드는 관리자 화면의 외부 시스템 제어판에서 전환

| 모의 서버 | 장애 모드 |
|---|---|
| 카드사 | 같은 내역 중복 전달, 청구액을 다르게 전달 |
| 은행 | 응답 지연, 무응답(이체는 처리), 은행 기록 금액 변경 |
| ERP | 일시 장애(503) |

### 기술 스택

| 구분 | 기술 |
|---|---|
| Backend | Java 17, Spring Boot 3.5, Spring Security, JWT, Spring Batch, MyBatis, Gradle |
| Frontend | React 19, TypeScript, Vite, React Router, TanStack Query, Axios, Ant Design, MSW |
| Database | Oracle Database 23ai Free, PostgreSQL 16(모의 서버), Flyway |
| Test | JUnit 5, Testcontainers, MockMvc, Mockito |
| Infra | Docker Compose, nginx, AWS Lightsail, GitHub Actions |

### ERD

업무 테이블 25개. 빨간색 테이블은 앱 DB 계정이 SELECT, INSERT만 할 수 있는 기록 테이블. 점선은 기본 범위 이후 추가로 구현한 기능의 테이블(예산, ERP 아웃박스, 감사 이력).

<details>
<summary>ERD 보기</summary>

![ERD](docs/images/erd.png)

</details>

<details>
<summary>메인 서버 API 목록(38개)</summary>

| 구분 | API |
|---|---|
| 인증 | `POST /api/auth/login` |
| 홈, 기준 정보 | `GET /api/home/summary`, `GET /api/departments`, `GET /api/account-codes` |
| 카드 내역 | `GET /api/card-transactions/my`, `POST /api/admin/card-transactions/collect` |
| 지출결의 | `POST /api/claims`, `PUT /api/claims/{id}`, `POST /api/claims/{id}/submit`, `DELETE /api/claims/{id}`, `GET /api/claims/my`, `GET /api/claims/{id}`, `GET /api/claims/approver-preview` |
| 결재 | `GET /api/approvals`, `POST /api/claims/{id}/approve`, `POST /api/claims/{id}/reject` |
| 전표 | `GET /api/journal-entries`, `GET /api/journal-entries/{id}` |
| 월 마감 | `POST /api/closings/{month}/runs`, `GET /api/closings/{month}`, `GET /api/closings/{month}/allocations` |
| 대사 | `GET /api/reconciliations/card-bills`, `POST /api/reconciliations/bank-transfers`, `GET /api/reconciliations/bank-transfers` |
| 카드 대금 이체 | `POST /api/transfers`, `POST /api/transfers/{no}/approve`, `GET /api/transfers`, `GET /api/transfers/preview`, `GET /api/transfers/{no}`, `POST /api/transfers/{no}/inquiry` |
| 예산 | `GET /api/budgets`, `POST /api/budget-transfers` |
| ERP 전송 | `GET /api/erp-outbox` |
| 관리자 | `GET /api/admin/members`, `PUT /api/admin/members/{id}/roles`, `PUT /api/admin/departments/{code}/manager`, `PUT /api/admin/members/{id}/unlock`, `GET /api/admin/member-audit-histories` |

오류 응답은 `{code, message, fieldErrors, traceId}` 형식으로 통일. 결의 생성과 상신, 이체 등록과 승인, 예산 이동은 `Idempotency-Key` 헤더 필수.

</details>

## 핵심 구현

### 카드 대금 이체와 응답 불명 처리

은행 응답이 없을 때 실패로 처리하면, 은행은 이미 이체했는데 다시 보내 대금이 두 번 나갈 수 있음. 응답이 없으면 결과를 모르는 상태로 두고 같은 이체번호로 다시 확인함.

| 은행 응답 | 이체 상태 | 처리 |
|---|---|---|
| 완료 | 완료(`DONE`) | 확정 |
| 실패, 400 | 실패(`FAILED`) | 확정 |
| 시간 초과, 연결 끊김, 5xx | 처리 중(`PROCESSING`) | 30초마다 이체번호로 재조회. 은행에 없는 번호면 같은 번호로 재전송 |
| 409, 처리 금액 불일치, 재조회 5회 후에도 미확정 | 수동 확인(`MANUAL_CHECK`) | 담당자가 확인 |

- 이체번호를 은행 `Idempotency-Key`로 사용해 몇 번을 재전송해도 출금은 1회
- 등록자와 다른 재무 담당자가 승인해야 은행으로 요청(2인 승인). 은행 호출은 승인 커밋 뒤 트랜잭션 밖에서 실행
- 이체 금액은 요청으로 받지 않고 확정된 마감의 청구 총액을 사용. 매일 09시 전날 이체를 은행 기록과 대사

### 결재, 전표, 예산

- 승인, 전표 생성, 부서 예산 차감, ERP 전송 대기 행 저장을 한 트랜잭션으로 처리. 예산이 부족하거나 하나라도 실패하면 전체 롤백
- 결의 행을 잠근 뒤 상태를 재확인해 동시 승인에도 전표 1건. 카드 취소는 원 전표를 고치지 않고 반대 분개로 처리
- 예산 이동과 결의 승인이 예산 행을 같은 순서(부서 코드 오름차순)로 잠가 교착 방지

### 월 마감과 청구 대사

- Spring Batch로 전표를 500건씩 처리하고 처리 위치를 배부 결과와 함께 커밋해 중단 지점부터 재시작. 배부 결과 UNIQUE로 재실행해도 중복 반영 없음
- 카드사 청구 총액과 건수를 장부와 비교하고, 다르면 원인 거래를 찾아 마감 확정 차단. 확정된 달만 대금 이체 가능

### 대외 연동

- 카드 내역은 5분마다 수신하고, 카드사, 승인번호, 승인·취소 구분 조합의 UNIQUE 제약으로 중복 제거
- ERP 전송은 아웃박스 방식. ERP 장애 중에도 승인은 성공하고, 복구 후 같은 전표번호로 재전송
- 모의 은행과 ERP도 멱등키별 처리 결과를 저장해 같은 요청은 한 번만 처리

### 인증과 권한

- JWT 로그인. 요청마다 사용자 상태와 권한을 다시 조회해 권한 변경이 다음 요청부터 반영
- 결재자는 조직도로 지정하고 본인 결의 승인 금지. 로그인 5회 연속 실패 시 계정 잠금, 권한 변경과 잠금 해제는 감사 이력에 기록

### 화면

- 결의 작성 화면, 이체 확인 창, 예산 이동 창이 열릴 때 멱등키를 만들고, 시간 초과나 5xx면 같은 키로 다시 전송
- 이체 시간 초과를 실패로 표시하지 않고, 처리 중인 이체와 마감은 폴링으로 갱신. 백엔드 완성 전에는 MSW Mock API로 개발

### 배포와 운영

- GitHub Actions에서 수동 실행하는 배포 스크립트가 배포 전 DB를 백업하고, 헬스체크 실패 시 직전 커밋의 이미지로 앱을 롤백(DB는 백업으로 수동 복구)
- DB 마이그레이션은 배포 단계의 전용 컨테이너(`db-migrate`)가 스키마 계정으로 실행하고, 앱은 권한이 제한된 앱 계정으로만 접속
- 전표, 이력 등 기록 테이블은 앱 DB 계정에 SELECT, INSERT 권한만 부여

## 테스트

- 동시성과 마감 테스트는 Testcontainers로 띄운 Oracle에서 실제 스레드로 실행하고, 대외 연동은 모의 서버 컨테이너에 장애를 주입해 검증
- 보호 장치(락, UNIQUE, 멱등키 등)를 하나씩 제거한 비교 테스트 24개를 함께 두어, 각 장치가 실제로 결과를 지키는지 확인

| 검증 상황 | 결과 | 보호 장치 제거 시 |
|---|---|---|
| 같은 결의 10건 동시 승인 | 전표 1건 | 결의 행 잠금과 전표 UNIQUE 제거 시 전표 2건 |
| 은행 무응답 후 재조회 | 출금 1건 | 시간 초과를 실패로 보고 재전송하면 100만 원 이체가 200만 원 출금 |
| 같은 달 마감 재실행 | 배부 중복 없음 | 배부 결과 UNIQUE 제거 시 배부 금액 2배 |
| 예산 100만 원 부서에 30만 원 결의 10건 동시 승인 | 3건만 승인 | 예산 행 잠금 제거 시 180만 원 승인 |
| A→B, B→A 예산 이동 동시 50건 | 모두 성공 | 락 순서와 대기 제한 제거 시 교착 발생 |

## 범위와 개선 과제

- 실제 카드사, 은행 연동은 기관 계약이 필요해 모의 서버와 JSON REST로 대체. 카드 대금은 결제일 자동 출금 대신 재무 담당자가 승인하는 이체로 단순화
- 3주 안에 정산 흐름과 장애 대응을 깊게 만들기 위해 부가세 공제 여부 판단, 금액별 다단계 결재, 실패로 확정된 이체의 같은 달 재이체는 범위에서 제외. 부가세는 카드사가 보낸 값을 그대로 쓰고, 결재는 부서장 1단계, 실패 이체는 화면에 표시해 담당자가 처리
- 다음으로 만들 것은 이체 완료 시 미지급금을 상계하는 지급 전표와 실패 이체의 재등록 흐름

## 실행 방법

Docker와 Docker Compose v2.24.4 이상 필요.

```bash
cp .env.example .env          # change_me_로 시작하는 값을 모두 변경(JWT_SECRET은 32바이트 이상)
docker compose up -d --build
docker compose ps -a          # db-migrate는 Exited (0), 나머지는 running이면 정상
```

- 첫 실행은 이미지 빌드와 Oracle 초기화로 수 분 걸림. `db-migrate`가 마이그레이션을 마친 뒤 `backend`가 시작됨
- 접속: `https://localhost:18443`(`http://localhost:18080`은 HTTPS로 이동). 로컬은 nginx가 자체 서명 인증서를 만들어 브라우저 경고가 뜸. 3000번 포트는 정적 파일만 서빙하므로 화면은 이 주소로 접속
- 로컬 포트 1521, 5432, 3000, 8080~8083, 18080, 18443을 사용함. 이미 쓰는 포트가 있으면 `.env`에서 변경
- 컨테이너를 내려도 데이터는 볼륨에 남음. 처음 상태로 되돌리려면 `docker compose down -v`(DB 데이터 삭제)
- 초기 계정 비밀번호는 모두 `password1234`

| 계정 | 역할 |
|---|---|
| `kim.employee` | 영업1팀 직원 |
| `kim.manager` | 영업1팀 부서장(결재자) |
| `finance.lee` | 재무팀장(이체 등록). 재무팀 부서장이라 결재함도 보임 |
| `finance.park` | 재무 담당(이체 승인) |
| `admin` | 시스템 관리자. 경영지원본부 부서장이라 결재함도 보임 |

- 카드 사용 내역은 `admin`으로 로그인해 외부 시스템 제어판에서 발생시킴. 제어판을 열 때 뜨는 인증 창에는 `.env`의 `SIM_BASIC_AUTH_USER`, `SIM_BASIC_AUTH_PASSWORD` 입력
- 시연 데이터의 부서 예산은 2026년 11월, 12월분. 다른 달 사용분을 시연하려면 [backend README](backend/README.md#알아-둘-점)의 예산 추가 SQL을 먼저 실행

테스트는 Testcontainers가 Oracle과 모의 서버 컨테이너를 직접 띄움. 모의 서버 이미지가 없으면 먼저 빌드(위 전체 실행을 했다면 이미 있음).

```bash
docker build -t card-settlement/mock-card:local ./mock-card
docker build -t card-settlement/mock-bank:local ./mock-bank
docker build -t card-settlement/mock-erp:local ./mock-erp
cd backend
./gradlew test                # Windows는 .\gradlew.bat test
```

모듈별 상세와 일부만 실행하는 방법은 [backend](backend/README.md), [frontend](frontend/README.md), [infra](infra/README.md) README 참고. 실행 중 문제는 [infra README의 문제 해결](infra/README.md#문제-해결) 참고. 모의 서버별 API는 [mock-card](mock-card/README.md), [mock-bank](mock-bank/README.md), [mock-erp](mock-erp/README.md)

## 팀 구성과 협업

| 이름 | 역할 | 담당 |
|---|---|---|
| 조성우 | 팀장, 백엔드 | 결재와 전표, 월 마감과 대사, 카드 대금 이체, 예산 통제, ERP 아웃박스, 공통 멱등 처리 |
| 박서준 | 백엔드 | JWT 인증과 권한, 결의 작성과 상신, 결재함, 홈과 관리자 API, 로그인 잠금과 감사 이력 |
| 윤제정 | 프론트엔드 | 전체 화면, 외부 시스템 제어판, 멱등키와 폴링 공통 처리, 실제 서버 연동 확인 |
| 한승희 | 인프라 | 모의 카드사, 은행, ERP 서버, Docker Compose와 nginx, CI/CD, 배포, 백업과 복구 |

- 기획서, 테이블 정의서, API 명세서, 인터페이스 정의서를 구현 전에 확정하고, 모의 서버 API는 백엔드가 계약을 정해 인프라와 병렬 개발
- develop 브랜치 보호, 기능 브랜치에서 PR과 CI를 거쳐 반영
- 카드 수신, 결재, 전표, 마감, 대사, 이체, 예산, ERP, 멱등 처리, 외부 호출, 마이그레이션 경로는 [CODEOWNERS](.github/CODEOWNERS)와 develop 룰셋으로 PR 작성자가 아닌 다른 백엔드 개발자의 승인이 있어야 merge

## 디렉터리 구조

```
.
├── backend/                     메인 서버(Spring Boot, MyBatis, Spring Batch, Oracle)
│   └── src/
│       ├── main/java/com/cardsettlement/
│       │   ├── auth/            로그인, JWT, 보안 설정
│       │   ├── admin/           사용자, 권한, 감사 이력 관리
│       │   ├── home/            홈 요약
│       │   ├── department/      부서 조회
│       │   ├── account/         계정과목 조회
│       │   ├── card/            카드 내역 수신, 조회
│       │   ├── claim/           지출결의 작성, 상신
│       │   ├── approval/        결의 승인, 반려, 결재함
│       │   ├── ledger/          전표, 반대 분개
│       │   ├── budget/          부서 예산 조회, 이동, 통제
│       │   ├── closing/         월 마감 배치, 부서 배부
│       │   ├── recon/           카드사 청구 대사, 은행 이체 대사
│       │   ├── transfer/        카드 대금 이체, 재조회
│       │   ├── erp/             ERP 아웃박스 전송
│       │   └── common/          멱등 처리, 외부 호출, 오류 응답, traceId, 설정, DB 마이그레이션 실행
│       ├── main/resources/
│       │   ├── application.yml
│       │   ├── mapper/          MyBatis 매퍼 XML
│       │   └── db/migration/    Flyway V1~V10
│       └── test/                단위, 통합, 동시성, 대외 연동 테스트와 테스트 공통 지원
├── frontend/                    React 화면
│   └── src/                     app, api, pages, components, layouts, auth, lib, mocks(MSW)
├── mock-card/                   모의 카드사(Spring Boot, MyBatis, PostgreSQL)
├── mock-bank/                   모의 은행
├── mock-erp/                    모의 ERP
├── infra/
│   ├── nginx/                   리버스 프록시, HTTPS, 제어판 기본 인증
│   ├── oracle/init/             Oracle 스키마 계정, 앱 계정 생성
│   ├── postgres/init/           모의 서버별 DB, 계정 생성
│   ├── scripts/                 배포, 백업, 복구, 헬스체크 진단
│   └── *.md                     인프라 가이드, 배포, 운영 런북, 시연 시나리오, Testcontainers 가이드
├── docs/images/                 README 이미지
├── .github/                     CI/CD 워크플로 6개, CODEOWNERS, PR 템플릿
├── docker-compose.yml           전체 서비스 구성
├── docker-compose.prod.yml      배포용 설정(외부 공개 포트 제한)
└── .env.example                 환경변수 예시
```
