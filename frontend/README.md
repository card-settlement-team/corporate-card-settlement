# frontend

법인카드 정산·지급 시스템의 화면. 직원, 결재자, 재무, 관리자가 쓰는 업무 화면과 외부 시스템 제어판을 담당한다.
API 호출은 팀 설계 문서인 API 명세서를, 제어판(`/sim/**`)은 인터페이스 정의서를 따른다.
시스템 전체 소개와 전체 실행 방법은 [루트 README](../README.md) 참고.

| 구분 | 기술 |
|---|---|
| 기본 | React 19, TypeScript, Vite 8 |
| UI 컴포넌트 | Ant Design 6 |
| 라우팅 | React Router 7 |
| 서버 상태 관리 | TanStack Query 5, Axios |
| API 모킹 | MSW(개발 모드에서만) |
| 린트, 타입 검사 | oxlint, `tsc` |

## 화면

로그인 화면은 하나이고, 사용자 권한에 따라 메뉴 그룹이 추가로 보인다(`src/app/menu.tsx`).

| 메뉴 | 권한 | 화면 |
|---|---|---|
| 홈 | 모두 | 권한별 할 일 요약 |
| 내 경비 | 모두 | 카드 사용 내역, 지출결의 작성, 내 결의 현황 |
| 결재함 | 결재자(부서장) | 결재 대기·완료. 부서 예산이 부족하면 승인되지 않고 결재 대기로 남는다 |
| 재무 | 재무 | 전표 조회, 월 마감, 대사 결과(카드사 청구·은행 이체), 카드 대금 이체, 부서 예산, ERP 전송 현황 |
| 관리 | 관리자 | 사용자·권한(잠금 해제, 감사 이력), 외부 시스템 제어판 |

- 카드 대금 이체는 2인 승인이다. 한 재무 담당자가 [이체 등록]을 하면 '승인 대기'가 되고, 등록하지 않은 다른 재무 담당자가 [승인]해야 은행에 요청된다. 승인 버튼은 서버 응답의 `approvable`이 true일 때만 보인다.
- 은행이 응답하지 않으면 이체는 '처리 중'으로 보인다. 서버가 30초마다 같은 이체번호로 재조회하고, 5회 안에 확정하지 못하면 '수동 확인 필요'가 된다. 화면에는 [다시 조회]만 있고 [다시 이체]는 없다(이중 지급 방지).
- 외부 시스템 제어판에서는 모의 카드사·은행·ERP의 장애 모드를 바꾸고, 시연용 카드 사용 내역을 만든다. 월 마감은 지난달까지만 할 수 있어서 카드 사용 일시의 기본값은 '지난달'이다('지금', '직접 고르기'도 고를 수 있다). 시연 순서는 [`infra/DEMO_SCENARIO.md`](../infra/DEMO_SCENARIO.md) 참고.

## 실행 방법

Node 24 이상이 필요하다.

```bash
cd frontend
npm install
npm run dev        # http://localhost:5173
```

| 명령 | 하는 일 |
|---|---|
| `npm run dev` | 개발 서버. 기본은 Mock API(MSW)를 쓴다 |
| `npm run build` | 타입 검사(`tsc -b`) 후 `dist/`로 빌드 |
| `npm run typecheck` | 타입 검사만 |
| `npm run lint` | oxlint |
| `npm run preview` | 빌드 결과 미리 보기 |

### Mock API(MSW)

- 개발 서버는 기본으로 `src/mocks/`의 Mock 응답을 쓴다. 값은 API 명세서의 예시 응답을 따른다.
- Mock API의 데이터는 브라우저 메모리에 있어서 새로 고침하면 처음 상태로 돌아간다.
- 배포 빌드에는 MSW와 테스트 계정이 들어가지 않는다. Mock API 코드는 개발 모드에서만 불러오고, `Dockerfile`이 `mockServiceWorker.js`를 지운다.

Mock API에는 아래 테스트 계정이 있다. 비밀번호는 모두 `password`이고, Mock API에서만 쓸 수 있다.

| 아이디 | 권한 |
|---|---|
| `kim.employee` | 직원 |
| `park.lead` | 직원, 결재자(부서장) |
| `lee.finance` | 직원, 재무(이체 등록) |
| `park.finance` | 직원, 재무(이체 승인) |
| `choi.admin` | 직원, 관리자 |

### 로컬에서 실제 서버에 연결

1. 저장소 루트에서 `.env.example`을 `.env`로 복사하고 `change_me_`로 시작하는 값을 바꾼다(`.env`는 Git에 올라가지 않는다).
2. 저장소 루트에서 DB, 메인 서버, 모의 카드사·은행·ERP를 띄운다. 첫 빌드는 몇 분 걸린다.
   ```bash
   docker compose up -d --build oracle-db postgres-db mock-card mock-bank mock-erp backend
   ```
   `db-migrate`(Flyway)는 따로 적지 않아도 함께 실행되고, `backend`는 `db-migrate`가 스키마를 만든 뒤에 뜬다.
3. `frontend/.env.example`을 `frontend/.env.local`로 복사하고 `VITE_USE_MOCK=false`로 바꾼 뒤 `npm run dev`를 실행한다.
4. 로그인 계정은 `backend/src/main/resources/db/migration/V5__insert_initial_data.sql`의 초기 사용자다. 초기 비밀번호는 모두 `password1234`(로컬 시연용)다.

| 아이디 | 역할 |
|---|---|
| `kim.employee` | 직원(김직원, 영업1팀) |
| `kim.manager` | 결재자(김팀장, 영업1팀 부서장) |
| `finance.lee` | 재무(이재무). 월 마감, 이체 등록. 재무팀 부서장이라 결재함도 보인다 |
| `finance.park` | 재무(박재무). 이체 승인 |
| `admin` | 관리자. 사용자·권한, 외부 시스템 제어판. 경영지원본부 부서장이라 결재함도 보인다 |

- 결재자 권한은 DB에 저장하지 않고, 부서장 여부로 서버가 계산한다.
- 로그인은 탭마다 따로 저장된다(sessionStorage). 새 탭을 열어 계정별로 로그인하면 한 브라우저에서 여러 역할을 오갈 수 있다. 탭을 복제하면 로그인도 같이 복사될 수 있다.
- 결의 승인 때 차감하는 예산은 카드 사용 월 기준인데, 초기 예산은 2026년 11월, 12월분만 있다. 2027년 1월 이후 카드 사용분은 승인할 때 `BUDGET_NOT_ALLOCATED`로 막힌다. 예산 월을 추가하는 방법은 [backend README](../backend/README.md#알아-둘-점) 참고.

### 개발 서버 프록시(`vite.config.ts`)

| 경로 | 보내는 곳 |
|---|---|
| `/api/**` | 메인 서버 `localhost:8080`(환경변수 `VITE_PROXY_API`로 바꿀 수 있다) |
| `/sim/card/X` | 모의 카드사 `localhost:8081/sim/X`(`/sim/card/mode`는 `/sim/mode`로) |
| `/sim/bank/X` | 모의 은행 `localhost:8082/sim/X` |
| `/sim/erp/X` | 모의 ERP `localhost:8083/sim/X` |

nginx(`infra/nginx/default.conf.template`)와 같은 규칙이다. nginx를 거치면 `/sim/**`에 기본 인증이 걸려 있어 제어판을 처음 열 때 브라우저 비밀번호 창이 뜬다. 창이 떠 있는 동안 요청이 취소되지 않도록 제어판 요청(`simApi`)은 제한 시간을 30초로 둔다(메인 서버 요청 `api`는 10초).

## 배포

- `Dockerfile`이 `VITE_USE_MOCK=false`로 빌드하고, 프론트엔드 컨테이너 안의 nginx(`nginx.conf`)가 정적 파일을 서빙한다. 새로 고침해도 화면이 열리도록 없는 경로는 `index.html`로 응답한다.
- 배포 환경에서는 바깥 nginx가 `/api/**`, `/sim/**`를 메인 서버와 모의 서버로, 나머지 경로를 프론트엔드 컨테이너로 넘긴다. 프론트엔드 컨테이너는 외부에 직접 열지 않는다.
- CI(`.github/workflows/frontend-ci.yml`)는 `frontend/`가 바뀐 PR과 main·develop push마다 린트, 타입 검사, 배포 빌드, Docker 빌드를 돌리고, 이미지에 MSW 파일(`mockServiceWorker.js`)이 없는지 확인한다.

## 폴더 구조

```
src/
  api/          API 호출과 타입. types.ts는 API 명세서를 옮긴 것(명세서가 바뀌면 여기부터 수정)
  app/          라우터, 메뉴(기획서 6장 화면 목록), TanStack Query 설정, 테마
  auth/         로그인 세션(sessionStorage), 화면 접근 가드
  components/   공통 컴포넌트(StatusTag, ErrorAlert, Money, StatCard, PageHeader, BrandMark, 결의 상세)
  layouts/      상단 바와 왼쪽 메뉴 레이아웃
  lib/          금액·날짜 표시, 상태 코드 한글·색, 오류, 멱등키, 폴링, 용도별 계정과목, 결재 확인 안내
  mocks/        Mock API(MSW). 개발 모드에서만 사용
  pages/        화면(my, approvals, claims, finance, admin)
```

## 팀 합의 규칙과 코드 위치

| 규칙 | 내용 | 코드 |
|---|---|---|
| 토큰 | sessionStorage에만 둔다(localStorage 금지). 로그아웃하면 토큰을 지운다 | `auth/session.ts` |
| 401 | 로그인 요청이 아닌 401(토큰 없음·만료)은 로그인 화면으로 보낸다. 로그인 실패(`LOGIN_FAILED`, `ACCOUNT_LOCKED`)는 message만 보여 준다 | `api/client.ts` |
| 권한 | 메뉴와 화면 가드는 안내용이다. 실제 권한은 서버가 요청마다 확인한다(403) | `auth/guards.tsx` |
| 오류 | 서버 message를 그대로 보여 주고, 분기는 code로 한다. 400 `fieldErrors`는 `items[0].purpose` 같은 필드 경로를 antd Form 경로로 바꿔 입력칸 옆에 표시한다 | `lib/errors.ts`, `components/ErrorAlert.tsx`(traceId 표시) |
| 문구 | 서버 메시지와 같은 말투로 안내는 "~습니다", 요청은 "~해 주세요"로 쓴다. 이력에 남은 자바 예외 이름은 '시간 초과', '연결 실패'로 바꿔 보여 준다 | `lib/errors.ts`의 `plainDetail` |
| 멱등키 | 결의 작성 화면, 이체 확인 창, 예산 이동 창이 열릴 때 만든다. 응답이 없거나(시간 초과, 연결 끊김) 5xx면 다시 제출할 때 같은 키를 쓰고, `REQUEST_IN_PROGRESS`는 1.5초 뒤 같은 키로 자동 재시도한다. 그 밖의 4xx나 성공 뒤에는 새 키를 쓴다. 요청 중에는 버튼을 비활성화한다 | `lib/idempotency.ts` |
| 이체 실행 | 응답이 없거나 5xx로 끝나도 '실패'로 보이지 않고 이체 목록을 다시 조회한다 | `pages/finance/TransfersPage.tsx` |
| 폴링 | 3초 주기는 처리 중인 이체, 진행 중인 마감, 보낼 ERP 건(대기·재시도 대기)이 있을 때만 돌고, 없으면 멈춘다(승인 대기 이체만 있으면 30초). 제어판은 3초, 결재 배지와 홈은 30초 | `lib/polling.ts` |
| 재시도 | 조회는 4xx면 다시 부르지 않고, 연결 오류·5xx일 때만 한 번 더 부른다. 상태를 바꾸는 요청은 자동 재시도하지 않는다 | `app/queryClient.ts` |
| 표시 | 금액은 천 단위 쉼표와 "원"을 붙이고, 상태는 색과 글자를 함께 표시한다 | `lib/format.ts`, `lib/codes.ts` |
| 화면 표시값 | `deletable`, `approvable`, 예상 결재자, 이체 미리 보기 금액은 버튼 표시용이다. 실제 판단은 서버가 다시 한다. 이체 금액과 예산 차감도 서버가 계산한다 | `api/types.ts` |
