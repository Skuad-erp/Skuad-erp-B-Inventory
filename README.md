# SKUad ERP Inventory

현대 파츠 통합 부품 ERP에서 **창고, 재고, 재고 이력**을 관리하는 백엔드 서비스입니다.
구매 입고, 지점 출고와 도착, 현장 사용, 재고 조정 등 수량을 바꾸는 처리는 모두 Inventory를 거칩니다.

- 관련 레포: [Infra(Gateway, Compose)](https://github.com/Skuad-erp/Skuad-erp-B-Infra), [User/Auth](https://github.com/Skuad-erp/Skuad-erp-B-User-auth), [Item](https://github.com/Skuad-erp/Skuad-erp-B-Item), [Procurement](https://github.com/Skuad-erp/Skuad-erp-B-Procurement), [Sales](https://github.com/Skuad-erp/Skuad-erp-B-Sales), [웹](https://github.com/Skuad-erp/Skuad-erp-web), [모바일](https://github.com/Skuad-erp/Skuad-erp-mobile)

## 기술 스택

| 분야 | 사용 기술 |
| --- | --- |
| 언어, 프레임워크 | Java 17, Spring Boot 4.2 |
| DB | PostgreSQL 17, Spring Data JPA, Flyway |
| 인증 | Spring Security (OAuth2 Resource Server, Client) |
| 테스트 | JUnit, Testcontainers |
| 배포 | Docker, GitHub Actions, GHCR |

## 다른 서비스와의 관계

```mermaid
flowchart LR
    P[Procurement] -->|구매 입고| I[Inventory]
    S[Sales] -->|지점 출고, 도착| I
    U[User/Auth] -->|소속 확인| I
    I -->|자동 발주| S
    I -->|부품 정보 조회| T[Item]
    T -->|바뀐 부품 정보| I
```

서비스마다 DB가 따로 있어 다른 서비스의 DB를 직접 읽지 않고 내부 API로만 주고받습니다.

## API

### 화면용 API

Gateway를 거쳐 웹과 모바일이 호출합니다. 사용자 Access 토큰이 필요합니다.

| 메서드 | 경로 | 설명 | 권한 |
| --- | --- | --- | --- |
| GET | `/api/stocks` | 재고 목록 (검색, 창고·상태 필터, 정렬, 페이지) | 전원 |
| GET | `/api/stocks/summary` | 재고 화면 상단 지표 | 전원 |
| GET | `/api/stocks/items/{sku}` | 부품별 재고 상세 | 전원 |
| GET | `/api/stocks/{warehouseCode}/{sku}` | 창고 하나의 부품 재고 | 전원 |
| PATCH | `/api/stocks/{warehouseCode}/{sku}/safety-stock` | 창고별 안전재고 수정 | 관리자 |
| GET | `/api/stock-movements` | 재고 이동 이력 (검색, 창고·유형·기간 필터) | 전원 |
| POST | `/api/stock-usages` | 현장 사용 등록, 필요하면 자동 발주 | 지점 |
| POST | `/api/stock-adjustments` | 재고 조정 (증가, 감소, 실사 보정) | 관리자 |
| GET | `/api/stock-adjustments/{adjustmentNo}` | 조정 결과 | 관리자 |
| GET | `/api/stock-adjustments/stocktake-match-rate` | 실사 일치율 | 관리자 |
| GET | `/api/warehouses` | 창고 목록 | 전원 |
| GET | `/api/warehouses/options` | 재고 조회용 창고 선택 목록 | 전원 |
| GET | `/api/warehouses/{warehouseCode}` | 창고 상세 | 전원 |
| POST | `/api/warehouses` | 창고 등록 | 관리자 |
| PATCH | `/api/warehouses/{warehouseCode}` | 창고 수정 | 관리자 |
| PATCH | `/api/warehouses/{warehouseCode}/activation` | 활성, 비활성 전환 | 관리자 |
| GET | `/api/tenancies` | 소속 목록 | 전원 |
| GET | `/api/inventory/dashboard` | 본사 대시보드 재고 지표 | 본사 |

- 본사: `ADMIN`, `HQ_MANAGER`, `HQ_STAFF`
- 관리자: `ADMIN`, `HQ_MANAGER`
- 지점: `BRANCH_MANAGER`, `BRANCH_STAFF`
- **지점 사용자는 자기 지점의 재고와 이력만 봅니다.** 다른 지점을 요청하면 그 지점이 있는지 알 수 없게 404로 답합니다.

### 내부 API

다른 백엔드 서비스만 호출합니다. 서비스 토큰이 필요하고 Gateway에는 공개하지 않습니다.

| 메서드 | 경로 (`/internal/inventory` 아래) | 설명 | 허용된 호출자 |
| --- | --- | --- | --- |
| POST | `/stock-changes` | 구매 입고, 지점 출고, 지점 도착 반영 | procurement, sales |
| GET | `/stock-changes/{orderNo}/{changeType}` | 반영 결과 조회 | procurement, sales |
| POST | `/stock-changes/{orderNo}/{changeType}/void` | 아직 반영되지 않은 처리를 앞으로도 반영하지 않게 막음 | procurement, sales |
| POST | `/stocks/availability` | 가용 재고 조회 | sales |
| GET | `/warehouses/search` | 지점명 검색 | sales |
| GET | `/warehouses/{warehouseCode}` | 창고 조회 | procurement, sales |
| GET | `/tenancies/{tenancyCode}` | 소속 확인 | user-auth |
| PUT | `/item-snapshots/{sku}` | 바뀐 부품 정보 받기 | item |

`stock-changes`는 처리 종류도 확인합니다. 구매 입고(`PO_RECEIVE`)는 procurement, 출고(`SO_SHIP`)와 도착(`SO_ARRIVE`)은 sales만 요청할 수 있습니다.

### 응답 형식

```json
{ "success": true, "data": { }, "error": null }
```

```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "STOCK_INSUFFICIENT",
    "message": "재고가 부족합니다.",
    "details": {
      "lines": [{ "lineNo": 1, "sku": "ENG-OIL-5W30-1L", "requestedQuantity": 9999, "currentQuantity": 235 }]
    }
  }
}
```

| 코드 | 상태 | 상황 |
| --- | --- | --- |
| `STOCK_INSUFFICIENT` | 409 | 재고보다 많이 출고하거나 사용하려고 함 |
| `STOCK_VERSION_CONFLICT` | 409 | 조정하는 사이 재고가 바뀜 |
| `STOCK_CHANGE_KEY_MISMATCH` | 422 | 이미 처리한 주문인데 내용이 다름 |
| `STOCK_USAGE_KEY_MISMATCH` | 422 | 이미 처리한 현장 사용 요청인데 내용이 다름 |
| `STOCK_CHANGE_VOIDED` | 409 | 반영을 막아 둔 주문 |
| `WAREHOUSE_NOT_FOUND` | 404 | 없는 창고이거나 볼 수 없는 다른 지점 |
| `ITEM_SERVICE_UNAVAILABLE` | 503 | Item에서 부품 정보를 확인할 수 없음 |
| `VALIDATION_ERROR` | 400 | 입력값 오류, `details`에 항목별 안내 |

## 주요 동작

### 같은 요청이 두 번 와도 한 번만 반영

응답이 끊기면 호출한 쪽은 재고가 바뀌었는지 알 수 없어 다시 요청합니다. 이때 재고가 두 번 바뀌지 않도록 요청마다 구분할 값을 둡니다.

| 처리 | 같은 요청인지 구분하는 값 |
| --- | --- |
| 구매 입고, 출고, 도착 | 주문번호 + 처리 종류 |
| 현장 사용 | 앱이 만든 `requestId` |

- 같은 값이 다시 오면 재고는 그대로 두고 처음 결과를 답합니다.
- 현장 사용의 수량은 처음 결과 그대로지만, 자동 발주 상태(`autoReplenish`)는 다시 요청한 시점의 상태입니다. 처음에 `PENDING`이었어도 나중에는 `CREATED`와 발주 번호가 올 수 있습니다.
- 값은 같은데 내용이 다르면 422로 거절합니다.
- 동시에 와도 한 건씩 처리하고, 잠근 뒤 이미 처리했는지 다시 확인합니다.

### 여러 사람이 같은 재고를 바꿀 때

- **재고 행을 잠근 뒤 수량을 확인합니다.** 남은 재고보다 많이 빠지거나 음수가 되지 않습니다.
- **여러 부품은 항상 SKU 순서로 잠급니다.** 서로 상대의 잠금을 기다리다 멈추는 일을 막습니다.
- **주문의 한 줄이라도 재고가 부족하면 전체를 거절합니다.**
- **재고 조정은 화면에서 본 `version`을 확인합니다.** 그사이 재고가 바뀌었으면 409로 알립니다.

### 재고 이력

- 재고 변경과 이력을 한 트랜잭션으로 저장해, 둘 중 하나만 남지 않습니다.
- **저장된 이력은 수정하거나 삭제할 수 없습니다.** DB 트리거가 막고, 잘못된 수량은 새 조정으로 바로잡습니다.
- 이력마다 일시, 창고, 부품, 유형, 수량, 사유, 출처 번호, 담당자가 남습니다.

### 현장 사용과 자동 발주

```mermaid
flowchart LR
    A[현장 사용 등록] --> B[재고 차감과 이력 저장]
    B --> C{안전재고보다 적은가}
    C -->|아니오| D[완료]
    C -->|예| E[Sales에 부족한 수량 발주 요청]
    E -->|발주 번호 받음| D
    E -->|결과를 모름| F[보류]
    F -->|5분 간격, 최대 12회| E
```

- 자동 발주는 재고 차감이 확정된 뒤 요청합니다. 발주에 실패해도 이미 쓴 부품의 차감은 그대로 둡니다.
- 진행 중인 발주가 있으면 새로 만들지 않고 그 발주에 연결합니다.
- 다시 보내도 Sales가 사용 번호로 같은 요청인지 확인해 발주는 한 번만 생깁니다.

### 재고 상태와 실사 일치율

| 상태 | 기준 |
| --- | --- |
| 없음 (`OUT`) | 현재고 0 |
| 부족 (`SHORTAGE`) | 안전재고보다 적음 |
| 과잉 (`EXCESS`) | 안전재고가 1 이상이고, 현재고가 그 3배를 넘음 |
| 정상 (`NORMAL`) | 그 외 |

- 안전재고는 창고별로 정한 값을 먼저 쓰고, 없으면 부품의 기본값을 씁니다.
- 실사 일치율 = 실제 수량과 시스템 수량이 같았던 실사 ÷ 전체 실사 × 100

### 부품 정보 사본

재고 화면과 이력에서 부품명을 보여 주고 검색하려고 부품 정보의 사본을 저장합니다. 원본은 Item에 있고 세 가지 방법으로 맞춥니다.

1. 부품이 바뀔 때마다 Item이 보내 줍니다.
2. Inventory가 시작할 때 Item의 전체 목록과 맞춥니다.
3. 재고를 바꾸는데 사본에 없는 부품이면 Item에서 바로 가져옵니다.

늦게 도착한 옛 값이 새 값을 덮어쓰지 않도록 수정 시각이 더 최신일 때만 반영합니다.

### 인증과 권한

- 사용자 토큰과 서비스 토큰을 따로 검증합니다. 사용자 토큰으로 내부 API를 부르거나 그 반대로 부르면 401입니다.
- 토큰이 유효해도 역할이나 호출 서비스가 허용되지 않으면 403입니다.
- 권한 규칙을 등록하지 않은 API는 기본으로 막습니다. 화면용 API에서 없는 주소는 404, 지원하지 않는 메서드는 405로 답합니다.

## 로컬 실행

JDK 17과 Docker가 필요합니다. 아래 명령은 이 레포의 최상위 폴더에서 실행합니다.

```bash
docker compose up -d --wait
SPRING_PROFILES_ACTIVE=dev ./gradlew bootRun
```

- DB: `localhost:5434`, 이름 `inventory_db`
- 기동 확인: [http://localhost:8080/actuator/health](http://localhost:8080/actuator/health)
- 8080 포트를 이미 쓰고 있으면 `SERVER_PORT=8081`처럼 바꿔 실행합니다.

```bash
curl "http://localhost:8080/api/stocks?keyword=ENG-OIL&warehouseCodes=WH-HQ-001&size=10"
```

처음 실행하면 Flyway가 테이블을 만들고 초기 데이터를 넣습니다.

| 데이터 | 넣는 조건 |
| --- | --- |
| 창고 85곳, 부품 사본 42종 | 항상, 이미 있으면 건너뜀 |
| 시연용 재고 | `dev` 프로필이거나 `INVENTORY_SEED_DEMOENABLED=true`이고, 재고와 이동 이력이 비어 있을 때 |
| 시연용 6개월 이동 이력 | 위 조건에 더해 재고 변경, 반영 막기, 조정, 현장 사용 기록도 없을 때 |

> `dev` 프로필은 로컬 개발용이라 **인증 없이 모든 요청을 허용**합니다. 배포 환경에서는 켜지 않습니다.
> 현장 사용과 재고 조정은 Item에서 부품 정보를 확인하므로 `dev`에서도 **Item과 User/Auth가 실행 중이어야** 합니다.
> 아래 환경변수의 `INVENTORY_CLIENT_SECRET`, `AUTH_TOKEN_URI`, `ITEM_BASE_URL`도 맞춰야 하며, 그렇지 않으면 503(`ITEM_SERVICE_UNAVAILABLE`)으로 답합니다. 이 기능은 Infra의 통합 Compose로 확인하는 것이 간단합니다.

종료할 때는 `docker compose down`, DB 데이터까지 지울 때는 `docker compose down -v`를 실행합니다.
전체 서비스를 함께 실행하는 방법은 [Infra README](https://github.com/Skuad-erp/Skuad-erp-B-Infra#readme)에 있습니다.

## 환경변수

`dev` 프로필은 DB 기본값이 있어 설정 없이 실행할 수 있습니다. 다만 Item이나 Sales를 부르는 기능은 `dev`에서도 서비스 토큰과 주소 설정이 필요합니다.
예시는 [.env.example](.env.example)에 있습니다.

| 환경변수 | 설명 | 기본값 |
| --- | --- | --- |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | DB 접속 정보 | 없음, 필수 |
| `AUTH_ISSUER_URI` | 토큰 발급자, 토큰의 `iss`와 같아야 함 | `http://user-auth:8080` |
| `AUTH_JWKS_URI` | 토큰 서명을 확인할 공개키 주소 | `http://user-auth:8080/oauth2/jwks` |
| `AUTH_TOKEN_URI` | 서비스 토큰 발급 주소 | `http://user-auth:8080/internal/oauth2/token` |
| `INVENTORY_CLIENT_ID` | 서비스 토큰을 받을 때 쓰는 이름 | `inventory` |
| `INVENTORY_CLIENT_SECRET` | 서비스 토큰을 받을 때 쓰는 비밀값, User/Auth와 같은 값 | 빈 값 |
| `SALES_BASE_URL` | Sales 주소 | `http://sales:8080` |
| `ITEM_BASE_URL` | Item 주소 | `http://item:8080` |
| `ITEM_SYNC_ON_STARTUP` | 시작할 때 Item과 부품 사본을 맞출지 여부 | `true` (`dev`는 `false`) |
| `INVENTORY_SEED_DEMOENABLED` | 시연용 재고와 이력을 넣을지 여부 | `false` (`dev`는 `true`) |

- `INVENTORY_CLIENT_SECRET`이 없으면 서비스는 실행되지만 Item과 Sales를 부르는 기능이 실패합니다.
- 비밀번호와 비밀값은 Git에 올리지 않습니다.

## 테스트

```bash
./gradlew build
```

테스트 236개를 실행합니다. 같은 요청을 동시에 보내거나 남은 재고보다 많이 출고하는 상황도 포함합니다.
Testcontainers가 PostgreSQL 17을 직접 띄우므로 Docker만 켜져 있으면 됩니다.

## 배포

| 시점 | 실행 내용 |
| --- | --- |
| main으로 가는 PR | 빌드, 테스트, Docker 이미지 빌드 확인 |
| main 머지 | 빌드, 테스트 → 커밋 SHA 태그로 GHCR에 이미지 발행 → EC2 자동 배포 |

워크플로는 [.github/workflows/ci.yaml](.github/workflows/ci.yaml)에 있습니다.

## 폴더 구조

```text
src/main/java/com/skuad/inventory
├── controller   화면용 API, 내부 API
├── service      재고 변경, 현장 사용, 조정, 이력, 창고, 자동 발주
├── repository   DB 접근, 잠금, 검색
├── domain       재고, 창고, 이력 엔티티와 상태, 오류 코드
├── dto          요청과 응답
├── client       Item, Sales 호출
└── global       보안, 예외 처리, 공통 응답, 초기 데이터

src/main/resources
├── db/migration   Flyway 마이그레이션
└── seed           창고, 부품, 재고, 이동 이력 초기 데이터 (CSV)
```
