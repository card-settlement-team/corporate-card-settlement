# 프론트엔드 (법인카드 정산 시스템)

React + Vite + TypeScript 화면. API 계약은 `API 명세서`, 제어판은 `인터페이스 정의서`(`/sim/**`)를 따른다. 기준 버전은 [`infra/DEMO_SCENARIO.md`](../infra/DEMO_SCENARIO.md) 첫 줄에 적힌 버전이다.

| 구분 | 사용 |
|---|---|
| 화면 | React 19, TypeScript, Vite |
| 부품 | Ant Design 6 (표, 폼, 날짜 선택) |
| 서버 데이터 | TanStack React Query 5 (조회, 캐시, 폴링), axios |
| 가짜 API | MSW (개발 모드에서만) |
| 검사 | oxlint, `tsc` |

## 화면

로그인은 하나이고, 권한에 따라 메뉴 그룹이 더 보인다(`src/app/menu.tsx`).

| 메뉴 | 권한 | 화면 |
|---|---|---|
| 홈 | 모두 | 권한별 할 일 요약 |
| 내 경비 | 모두 | 카드 사용 내역, 지출결의 작성, 내 결의 현황 |
| 결재함 | 결재자(부서장) | 결재 대기·완료. 예산이 모자라면 승인되지 않고 결재 대기로 남는다 |
| 재무 | 재무 | 전표 조회, 월 마감, 대사 결과(카드사 청구·은행 이체), 카드 대금 이체, 부서 예산, ERP 전송 현황 |
| 관리 | 관리자 | 사용자·권한(잠금 해제, 감사 이력), 외부 시스템 제어판 |

- **카드 대금 이체는 2인 승인이다.** 한 재무 담당자가 [이체 등록]을 하면 '승인 대기'가 되고, 등록하지 않은 다른 재무 담당자가 [승인]해야 은행으로 나간다. 승인 버튼은 서버가 준 `approvable`이 true일 때만 보인다.
- **은행이 응답하지 않으면 '처리 중'으로 보인다.** 서버가 30초마다 같은 이체번호로 재조회하고, 5회 안에 확정 못 하면 '수동 확인 필요'가 된다. 화면에는 [다시 조회]만 있고 [다시 이체]는 없다(이중 지급 방지).
- **외부 시스템 제어판**은 모의 카드사·은행·ERP의 장애 모드를 바꾸고, 시연용 카드 사용을 만든다. 월 마감은 지난달까지만 되므로 카드 사용은 사용 일시를 '지난달'로 만든다. 발표 순서는 [`infra/DEMO_SCENARIO.md`](../infra/DEMO_SCENARIO.md)를 본다.

## 실행

Node 24 이상이 필요하다.

```bash
cd frontend
npm install
npm run dev        # http://localhost:5173
```

| 명령 | 하는 일 |
|---|---|
| `npm run dev` | 개발 서버. 기본은 가짜 API(MSW)를 쓴다 |
| `npm run build` | 타입 검사(`tsc -b`) 후 `dist/`로 빌드 |
| `npm run typecheck` | 타입 검사만 |
| `npm run lint` | oxlint |
| `npm run preview` | 빌드 결과 미리 보기 |

### 가짜 API(MSW)

- 개발 서버는 기본으로 `src/mocks/`의 가짜 응답을 쓴다. 값은 API 명세서의 예시 응답을 따른다.
- 가짜 API의 데이터는 브라우저 메모리에 있어서 새로 고침하면 처음으로 돌아간다.
- 배포 빌드에는 MSW와 테스트 계정이 들어가지 않는다.

가짜 API 테스트 계정(비밀번호는 모두 `password`, 가짜 API에서만 동작):

| 아이디 | 권한 |
|---|---|
| `kim.employee` | 직원 |
| `park.lead` | 직원, 결재자(부서장) |
| `lee.finance` | 직원, 재무 (이체 등록) |
| `park.finance` | 직원, 재무 (이체 승인) |
| `choi.admin` | 직원, 관리자 |

### 진짜 서버에 붙여 보기 (로컬)

1. 저장소 루트에서 `.env.example`을 `.env`로 복사하고 `change_me_...` 값을 바꾼다(`.env`는 Git에 올라가지 않는다).
2. 저장소 루트에서 DB, 메인 서버, 모의 카드사·은행·ERP를 띄운다. 첫 빌드는 5분쯤 걸린다.
   ```bash
   docker compose up -d --build oracle-db postgres-db mock-card mock-bank mock-erp backend
   ```
   `backend`는 `db-migrate`(Flyway)가 스키마를 만든 뒤에 뜬다. `db-migrate`는 자동으로 함께 실행된다.
3. `frontend/.env.example`을 `frontend/.env.local`로 복사하고 `VITE_USE_MOCK=false`로 바꾼 뒤 `npm run dev`.
4. 로그인 계정은 `backend/src/main/resources/db/migration/V5__insert_initial_data.sql`의 초기 사용자다. 초기 비밀번호는 모두 `password1234`(로컬 시연용)다.

| 아이디 | 역할 |
|---|---|
| `kim.employee` | 직원(김직원, 영업1팀) |
| `kim.manager` | 결재자(김팀장, 영업1팀 부서장) |
| `finance.lee` | 재무(이재무). 월 마감, 이체 등록 |
| `finance.park` | 재무(박재무). 이체 승인 |
| `admin` | 관리자. 사용자·권한, 외부 시스템 제어판 |

로그인은 탭마다 따로 저장된다(sessionStorage). 새 탭을 열어 계정별로 로그인하면 한 브라우저에서 여러 역할을 오갈 수 있다. 탭을 복제하면 로그인도 같이 복사될 수 있다.

### 개발 서버 프록시 (`vite.config.ts`)

| 경로 | 보내는 곳 |
|---|---|
| `/api/**` | 메인 서버 `localhost:8080` |
| `/sim/card/X` | 모의 카드사 `localhost:8081/sim/X` (예: `/sim/card/mode` → `/sim/mode`) |
| `/sim/bank/X` | 모의 은행 `localhost:8082/sim/X` |
| `/sim/erp/X` | 모의 ERP `localhost:8083/sim/X` |

nginx(`infra/nginx/default.conf.template`)와 같은 규칙이다. 배포 서버에서는 `/sim/**`에 기본 인증이 걸려 있어 제어판을 처음 열 때 브라우저 비밀번호 창이 뜬다. 그래서 제어판 요청(`simApi`)은 제한 시간을 30초로 둔다(메인 서버 `api`는 10초).

## 배포

- `Dockerfile`이 `VITE_USE_MOCK=false`로 빌드하고, 정적 파일을 nginx(`nginx.conf`)로 내보낸다. 새로 고침해도 화면이 열리도록 모든 경로를 `index.html`로 돌린다.
- 배포에서는 바깥 nginx가 `/api/**`, `/sim/**`를 메인 서버와 모의 서버로 넘긴다. 프론트엔드 컨테이너는 내부망에서만 쓴다.
- CI(`.github/workflows/frontend-ci.yml`)는 PR마다 린트, 타입 검사, 배포 빌드, Docker 빌드를 돌리고, 이미지에 MSW 파일(`mockServiceWorker.js`)이 없는지 확인한다.

## 폴더

```
src/
  api/          API 호출과 타입. types.ts는 API 명세서를 옮긴 것(명세서가 바뀌면 여기부터)
  app/          라우터, 메뉴(기획서 6장 화면 목록), React Query 설정, 테마
  auth/         로그인 세션(sessionStorage), 화면 접근 가드
  components/   공통 컴포넌트(StatusTag, ErrorAlert, Money, StatCard, PageHeader, 결의 상세)
  layouts/      상단 바 + 왼쪽 메뉴
  lib/          금액·날짜 표시, 상태 코드 한글·색, 오류, 멱등키, 폴링
  mocks/        가짜 API(MSW). 개발 모드에서만
  pages/        화면 (my, approvals, claims, finance, admin)
```

## 팀 합의 규칙 (코드 위치)

- **토큰**: sessionStorage에만 둔다(localStorage 금지). 로그아웃은 토큰 삭제 → `auth/session.ts`
- **401**: `UNAUTHORIZED`면 로그인 화면으로, `LOGIN_FAILED`는 message만 → `api/client.ts`
- **권한**: 메뉴와 화면 가드는 안내용이다. 실제 권한은 서버가 요청마다 확인한다(403) → `auth/guards.tsx`
- **오류**: 화면은 서버 message를 그대로 보여 주고, 분기는 code로 한다. 400 `fieldErrors`는 입력칸 옆(`items[0].purpose` → antd Form 경로) → `lib/errors.ts`, `components/ErrorAlert.tsx`(traceId 표시)
- **문구**: 서버 메시지와 같게 안내는 "~습니다", 요청은 "~해 주세요"로 쓴다. 이력에 남은 자바 예외 이름은 '시간 초과', '연결 실패'로 바꿔 보여 준다 → `lib/errors.ts`의 `plainDetail`
- **멱등키**: 결의 작성 화면, 이체 확인 창, 예산 이동 창이 열릴 때 만든다. 5xx·시간 초과·`REQUEST_IN_PROGRESS`는 같은 키로 재시도, 그 밖의 4xx나 성공 뒤에는 새 키. 요청 중 버튼 비활성화 → `lib/idempotency.ts`
- **이체 실행이 시간 초과로 끝나도 '실패'로 보이지 않는다.** 이체 목록을 다시 조회한다
- **폴링**: 이체·마감·제어판·ERP 전송 3초, 결재 배지·홈 30초, 처리 중인 것이 없으면 멈춤 → `lib/polling.ts`
- **재시도**: 조회는 4xx면 다시 부르지 않고, 연결 오류·5xx만 한 번 더. 상태를 바꾸는 요청은 자동 재시도하지 않는다 → `app/queryClient.ts`
- **표시**: 금액은 천 단위 쉼표 + "원", 상태는 색과 글자를 함께 → `lib/format.ts`, `lib/codes.ts`
- **화면 표시값**: `deletable`, `approvable`, 예상 결재자, 이체 미리보기 금액은 버튼 표시용. 실제 판단은 서버가 다시 한다. 이체 금액과 예산 차감도 서버가 계산한다
