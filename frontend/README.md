# 프론트엔드 (법인카드 정산 시스템)

React + Vite + TypeScript 화면. API 계약은 `API 명세서 v0.0.7`, 제어판은 `인터페이스 정의서 v0.0.7`(`/sim/**`)을 따른다.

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

### 가짜 API(MSW)와 진짜 서버

- 개발 서버는 기본으로 `src/mocks/handlers.ts`의 가짜 응답을 쓴다. 값은 API 명세서의 예시 응답을 따른다.
- 가짜로 만들지 않은 API는 그대로 개발 서버 프록시로 넘어간다.
- 메인 서버에 붙일 때는 `.env.example`을 `.env.local`로 복사하고 `VITE_USE_MOCK=false`로 바꾼다.
- 배포 빌드에는 MSW와 테스트 계정이 들어가지 않는다.

가짜 API 테스트 계정(비밀번호는 모두 `password`, 가짜 API에서만 동작):

| 아이디 | 권한 |
|---|---|
| `kim.employee` | 직원 |
| `park.lead` | 직원, 결재자(부서장) |
| `lee.finance` | 직원, 재무 |
| `choi.admin` | 직원, 관리자 |

### 진짜 서버에 붙여 보기 (로컬)

1. 저장소 루트에서 `.env.example`을 `.env`로 복사하고 `change_me_...` 값을 바꾼다(`.env`는 Git에 올라가지 않는다).
2. 저장소 루트에서 DB·메인 서버·모의 카드사·은행을 띄운다. 첫 빌드는 5분쯤 걸린다.
   ```
   docker compose up -d --build oracle-db postgres-db mock-card mock-bank backend
   ```
3. `frontend/.env.local`에 `VITE_USE_MOCK=false`를 넣고 `npm run dev`.
4. 로그인 계정은 `backend/src/main/resources/db/migration/V5__insert_initial_data.sql`의 초기 사용자(`admin`, `finance.lee`, `kim.manager`, `kim.employee` 등)를 쓴다. 비밀번호는 같은 파일 주석에 있다.

메인 서버에 아직 없는 API를 쓰는 화면은 오류 안내가 뜬다. 정상이다.

### 개발 서버 프록시 (`vite.config.ts`)

| 경로 | 보내는 곳 |
|---|---|
| `/api/**` | 메인 서버 `localhost:8080` |
| `/sim/card/X` | 모의 카드사 `localhost:8081/sim/X` (예: `/sim/card/mode` → `/sim/mode`) |
| `/sim/bank/X` | 모의 은행 `localhost:8082/sim/X` |
| `/sim/erp/X` | 모의 ERP `localhost:8083/sim/X` (배포 nginx는 아직 503 `ERP_NOT_ENABLED`) |

nginx(`infra/nginx/default.conf.template`)와 같은 규칙이다. 배포 서버에서는 `/sim/**`에 기본 인증이 걸려 있다.

## 폴더

```
src/
  api/          API 호출과 타입. types.ts는 API 명세서를 옮긴 것(명세서가 바뀌면 여기부터)
  app/          라우터, 메뉴(기획서 6장 화면 목록), React Query 설정
  auth/         로그인 세션(sessionStorage), 화면 접근 가드
  components/   공통 컴포넌트(StatusTag, ErrorAlert)
  layouts/      상단 바 + 왼쪽 메뉴
  lib/          금액·날짜 표시, 상태 코드 한글·색, 오류, 멱등키, 폴링
  mocks/        가짜 API(MSW). 개발 모드에서만
  pages/        화면
```

## 팀 합의 규칙 (코드 위치)

- **토큰**: sessionStorage에만 둔다(localStorage 금지). 로그아웃은 토큰 삭제 → `auth/session.ts`
- **401**: `UNAUTHORIZED`면 로그인 화면으로, `LOGIN_FAILED`는 message만 → `api/client.ts`
- **오류**: 화면은 서버 message를 그대로 보여 주고, 분기는 code로 한다. 400 `fieldErrors`는 입력칸 옆(`items[0].purpose` → antd Form 경로) → `lib/errors.ts`, `components/ErrorAlert.tsx`(traceId 표시)
- **멱등키**: 결의 작성 화면·이체 확인 창이 열릴 때 만든다. 5xx·시간 초과·`REQUEST_IN_PROGRESS`는 같은 키로 재시도, 그 밖의 4xx나 성공 뒤에는 새 키. 요청 중 버튼 비활성화 → `lib/idempotency.ts`
- **이체 실행이 시간 초과로 끝나도 '실패'로 보이지 않는다.** 이체 목록을 다시 조회한다
- **폴링**: 이체·마감·제어판 3초, 결재 배지·홈 30초, 처리 중인 것이 없으면 멈춤 → `lib/polling.ts`
- **표시**: 금액은 천 단위 쉼표 + "원", 상태는 색과 글자를 함께 → `lib/format.ts`, `lib/codes.ts`
- **화면 표시값**: `deletable`, `approvable`, 예상 결재자, 이체 미리보기 금액은 버튼 표시용. 실제 판단은 서버가 다시 한다
