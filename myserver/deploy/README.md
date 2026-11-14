# 개발 서버 배포

Spring Boot · MySQL 8.4 · Caddy를 한 Linux 서버에서 실행하는 소규모 개발용 구성입니다. AWS 인스턴스와 방화벽 준비는 [AWS 안내](aws/README.md)를 참고하세요. 기존 로컬 DB나 앱 데이터를 복사하거나 수정하지 않습니다.

## 먼저 확인할 것

- Docker Engine, Compose 2.20 이상, Buildx 0.17 이상이 설치된 Linux 서버와 최소 2GB 메모리를 권장합니다. 빌드는 일시적으로 메모리를 더 사용하므로 다른 서비스를 함께 실행하지 마세요.
- 기본 구성은 공개 DNS 이름을 사용합니다. 예를 들어 `api.example.com`의 A 레코드를 서버 공인 IPv4에 연결합니다. 도메인이 없다면 아래의 공인 IP 인증서 구성을 명시적으로 선택합니다. 두 방식 모두 외부에서 TCP 80·443에 접속할 수 있어야 합니다.
- `SITE_ADDRESS`에는 프로토콜·경로 없이 호스트 이름 또는 IPv4만 넣습니다. Android 인증서 검증을 끄거나 HTTP로 로그인하지 마세요.
- DB의 3306과 앱의 8080은 외부에 열지 않습니다. MySQL은 내부 전용 네트워크에만 연결됩니다.
- 외부 AI·Google 로그인·주변 식당·운동 영상은 **기본 비활성**입니다. 우선 가입/로그인·건강 기록·음식/운동 검색을 확인한 뒤 API 키·사용자 동의·과금 한도를 별도로 검토해 활성화합니다.

`Dockerfile`은 Java 소스와 명시된 공개 리소스만 허용합니다. 로컬 실행 설정, `.env`, 원본 CSV, 메뉴 카탈로그, DB 덤프, 키는 이미지에 포함하지 않습니다. 이미지는 Java 17 비root 사용자(UID/GID 10001)로 실행합니다.

AWS 템플릿은 Docker Engine만 설치합니다. Linux x86_64 서버에서 Compose·Buildx가 없거나 위 최소 버전보다 낮다면 `sudo bash deploy/scripts/install-docker-plugins.sh`를 먼저 실행합니다. 공식 배포본의 SHA-256을 확인하며 호환되는 기존 플러그인은 유지합니다. 오래된 OS 플러그인은 그대로 두고 `/usr/local/lib/docker/cli-plugins`에 설치하되, 그 경로에 기존 파일이 있으면 덮어쓰지 않고 중단합니다. 버전 판정만 검사하려면 `bash deploy/scripts/install-docker-plugins.sh --self-test`를 사용합니다. 수동 설치 플러그인의 보안 업데이트는 별도로 확인하세요.

### 비공개 저장소의 최초 전송

허용 목록으로 검토한 소스와 두 마스터 CSV만 묶어 CloudShell에 업로드할 수 있습니다. 계정·건강 기록·사진·로컬 설정·키·DB 덤프는 넣지 않습니다. CSV의 번들 경로는 `import/data/`이며 이미지 안에는 포함되지 않습니다.

```bash
python3 deploy/scripts/transfer-bundle.py --bundle backend.tar.gz --sha256 검증한_SHA256 --instance-id 단일_EC2_ID --confirm-new-staging
```

CloudShell의 기존 임시 자격과 SSM만 사용하며 SSH·새 액세스 키·S3는 필요하지 않습니다. 파일·용량·해시를 검사하고 새 `/opt/morrow/incoming/<임의ID>/source`에만 전달합니다. 기존 배포와 비밀 파일·DB는 변경하지 않습니다. **SSM 명령 이력에 소스와 마스터 자료의 전송 내용이 남습니다.** 경로가 허용되더라도 파일 안에 비밀값이 있으면 전송하면 안 됩니다. 전달 성공은 앱 실행 검증 완료를 의미하지 않습니다.

## 1. 비밀 파일 준비

서버의 코드 디렉터리에서 실행합니다. 값은 터미널에 표시하지 않으며, Git이나 `.env`에 넣지 않습니다.

```bash
sudo bash deploy/scripts/init-secrets.sh
```

이 명령은 `/opt/morrow/secrets`에 새 파일 세 개를 만듭니다. 하나라도 이미 있으면 중단하며 기존 값을 덮어쓰지 않습니다.

| 파일 | 용도 | Linux 소유자 / 권한 |
| --- | --- | --- |
| `DB_PASSWORD` | 앱 전용 MySQL 계정 | `10001:10001` / `0400` |
| `JWT_SECRET` | 로그인 토큰 서명 | `10001:10001` / `0400` |
| `MYSQL_ROOT_PASSWORD` | MySQL 초기 관리자 설정 | `root:root` / `0400` |

상위 디렉터리는 `root:root / 0700`입니다. Compose의 **파일 기반 secret은 호스트 파일 권한을 그대로 사용**하므로 root 소유 `0600`으로 바꾸면 비root 앱이 읽지 못합니다. Compose `uid/gid/mode` 설정에 의존하지 않습니다. `sudo` 없는 Compose 실행은 Docker 권한 설정에 따릅니다. Docker 그룹 권한은 사실상 root 권한이므로 신뢰하는 관리자에게만 부여하세요.

비밀번호를 바꿀 때는 파일만 바꾸면 안 됩니다. 기존 MySQL 볼륨의 계정 비밀번호가 자동 변경되지 않습니다. JWT 키를 바꾸면 기존 로그인이 무효화될 수 있습니다. 생성된 파일은 저장소 밖에서 안전하게 별도 보관하세요.

## 2. 제공된 마스터 자료 전달

아래 **두 파일만** 승인된 원본에서 서버에 따로 전송합니다. 사용자 기록·DB 덤프는 사용하지 않습니다.

```text
/opt/morrow/import/data/food-master-v1.csv
/opt/morrow/import/data/exercise-master-v1.csv
```

로컬의 `src/main/resources/data/`에 있는 가공 음식 자료와 생성된 운동 자료를 사용합니다. 임의로 만든 대체 CSV는 사용하지 마세요. CSV 파일과 `import/data` 디렉터리는 컨테이너 UID 10001이 읽을 수 있어야 합니다(디렉터리 `0755`, 파일 `0444` 또는 `0644`). 원본 자료는 Git·이미지에 넣지 않습니다.

정상 서버는 이 파일들을 마운트하지도, 가져오지도 않습니다. 최초 초기화 컨테이너만 두 파일을 읽고, 다른 파일은 classpath에 추가하지 않습니다.

## 3. 새 빈 DB만 최초 초기화

```bash
export SITE_ADDRESS=api.example.com
docker compose -f deploy/compose.yaml build app
bash deploy/scripts/bootstrap-empty-db.sh --confirm-empty-database
```

초기화는 다음 조건을 모두 만족해야 진행됩니다.

1. 앱·Caddy·다른 초기화 컨테이너가 실행 중이지 않을 것.
2. `db:3306/morrow`에 앱 전용 계정으로 연결되고, 초기화 잠금을 얻을 것.
3. 대상 schema에 **테이블·뷰·루틴·이벤트가 하나도 없을 것**.
4. 두 CSV가 정상 파일이며 제공 자료 형식·행 수 검사를 통과할 것.

빈 DB 확인 후에만 일회성 Hibernate `update`와 마스터 가져오기를 허용합니다. Spring Boot `PropertiesLauncher`에 두 CSV만 추가해 기존 `ClassPathResource` 경로를 유지합니다. 완료 후 음식 **19,495건**, 운동 **80건**을 확인하고 초기화 앱을 종료합니다. 외부 AI 호출이나 사용자 계정 생성은 하지 않습니다.

다시 실행하면 기존 테이블이 있어 **거절**되는 것이 정상입니다. 중단·오류로 일부 schema가 만들어졌어도 자동 삭제·재시도·초기화를 하지 않습니다. 먼저 상태와 백업을 검토하세요. `docker compose down -v`, 테이블 삭제, 기존 DB에 `ddl-auto=update` 적용을 복구 수단으로 사용하지 마세요.

기존 DB를 연결해야 한다면 이 초기화 명령을 사용하지 않습니다. 별도 백업·schema 검토와 마이그레이션 계획이 필요합니다.

## 4. 정상 실행과 확인

```bash
docker compose -f deploy/compose.yaml up -d --wait app caddy
curl --fail https://api.example.com/healthz
docker compose -f deploy/compose.yaml ps
```

정상 응답은 `{"status":"UP"}`입니다. 시작 미완료나 DB 연결 실패는 503/DOWN만 반환하며 상세 서버·DB 정보는 공개하지 않습니다. 정상 실행은 `cloud` 프로필의 `ddl-auto=validate`, 마스터 import OFF이며 예상 schema와 다르면 시작에 실패합니다.

Caddy가 인증서를 발급·갱신하며 HTTP를 HTTPS로 전환합니다. 인증서 상태를 보관하는 `caddy-data` 볼륨을 유지하세요. DNS와 방화벽에 문제가 있으면 인증서 발급부터 해결해야 합니다. Android에는 이 HTTPS 주소를 서버 주소로 설정한 별도 빌드가 필요합니다. 에뮬레이터 전용 `10.0.2.2`는 실제 기기에서 사용할 수 없습니다.

### 도메인 없는 개발 테스트

최초 Caddy 실행은 CA 이용약관 동의를 포함합니다. 먼저 [Let's Encrypt Subscriber Agreement](https://letsencrypt.org/repository/)를 확인하고 운영자가 동의한 뒤 실행하세요. 자동화 도구가 대신 임의로 동의해서는 안 됩니다.

Let’s Encrypt 공인 IP 인증서는 `shortlived` 프로필을 사용합니다. 별도 도메인 가입 없이 쓸 수 있지만 약 6일마다 갱신이 필요하므로 Caddy의 자동 갱신과 영속 볼륨이 중요합니다.

```bash
export SITE_ADDRESS=실제_서버_공인_IPv4
docker compose -f deploy/compose.yaml -f deploy/compose.caddy-ip.yaml up -d --wait app caddy
curl --fail "https://${SITE_ADDRESS}/healthz"
```

IP 구성의 `default_sni`는 IP 접속 시 SNI를 보내지 않는 클라이언트도 처리합니다. 실제 기기 연결 전 인증서 IP SAN·유효기간과 자동 갱신 로그를 확인하세요. EC2를 중지했다가 시작해 공인 IP가 바뀌면 설정·앱 주소를 바꾸고 인증서를 새로 받아야 합니다. 장기 운영에는 도메인이 더 적합합니다. [공인 IP 인증서 안내](https://letsencrypt.org/2026/01/15/6day-and-ip-general-availability), [Caddy 옵션](https://caddyserver.com/docs/caddyfile/options)

CA 약관 확인은 기본 도메인 구성에서도 최초 실행 전에 필요합니다. 위의 두 Compose 파일을 함께 사용했다면 이후 시작·업데이트에도 같은 파일 조합을 유지하세요.

로그를 공유할 때는 먼저 개인정보·토큰·키 포함 여부를 확인하세요. `docker compose config`는 파일 경로와 일반 환경 설정만 보여주지만, secret 파일 자체를 출력하거나 컨테이너 환경에 비밀 값을 직접 넣지 마세요.

## 선택: 외부 API 연결

기본 구성의 외부 기능은 꺼져 있습니다. 사용을 승인한 키를 서버의 아래 파일에 **별도로 안전하게 전달한 뒤** `compose.apis.yaml`을 추가합니다. 키를 Git·이미지·`.env`·Compose 환경 변수·SSM 명령문에 넣거나 화면에 출력하지 마세요.

| 서버 파일 | 연결 기능 |
| --- | --- |
| `/opt/morrow/secrets/OPENAI_API_KEY` | 코치·사진 분석·맞춤 식당/메뉴 추천 |
| `/opt/morrow/secrets/GOOGLE_PLACES_API_KEY` | 주변 식당 검색·식당 사진 |
| `/opt/morrow/secrets/KSPO_API_KEY` | 공공 운동 영상·자세 안내. 발급한 **Decoding 원본 키** 사용 |

세 파일은 앱 UID/GID `10001:10001`, 권한 `0400`으로 두고 상위 secrets 디렉터리는 `root:root / 0700`을 유지합니다. 기존 `DB_PASSWORD`·`JWT_SECRET`·`MYSQL_ROOT_PASSWORD`는 바꾸지 않으며 최초 초기화·비밀 생성 명령도 다시 실행하지 않습니다. 파일 기반 secret을 기존 `configtree:/run/secrets/`에서 읽으므로 설정을 출력해도 키 값은 나오지 않습니다.

`deploy/scripts/api-secret-envelope.py`는 명시한 IntelliJ 실행 설정에서 이 세 키만 골라 CMS AES-256-GCM 암호문을 만듭니다. 서버에서 일회용 RSA 수신 키·공개 인증서를 먼저 생성하고, 개인키는 서버의 `api-receiver-<임시 식별자>/recipient.key`에 `root:root / 0400`으로 보관합니다. 공개 인증서만 로컬로 가져와 사용하며, 인증서가 의도한 서버에서 전달됐는지 확인하세요. 이 인증서는 전송 암호화용이지 웹 HTTPS 인증서가 아닙니다.

```bash
# 로컬: 키 값은 메모리와 OpenSSL stdin만 거치며 새 암호문 파일에만 저장합니다.
python3 -B deploy/scripts/api-secret-envelope.py encrypt --workspace-xml /explicit/path/workspace.xml --certificate /explicit/path/recipient.crt --output /explicit/path/new-api-keys.cms
# 서버: 암호문·검토한 helper만 전달한 뒤 root로 실행합니다. 기존 파일이 있으면 거절합니다.
python3 -I deploy/scripts/api-secret-envelope.py install --ciphertext /explicit/path/new-api-keys.cms --sha256 실제_암호문_SHA256 --receiver-key /opt/morrow/incoming/api-receiver-임시식별자/recipient.key
```

SSM에는 암호문만 전달하고 개인키·평문은 넣지 마세요. 설치 확인 후 자신이 생성한 일회용 수신 키와 암호문만 정리합니다. 실제 API 키 파일이나 기존 DB/JWT 파일은 삭제하지 않습니다. 합성 자료 검사는 `python3 -B -m unittest discover -s deploy/tests -p test_api_secret_envelope.py -v`이며 실제 키나 외부 API를 사용하지 않습니다.

```bash
# 공인 IP 인증서를 쓰는 경우. 도메인 구성은 compose.caddy-ip.yaml만 제외합니다.
docker compose -f deploy/compose.yaml -f deploy/compose.caddy-ip.yaml -f deploy/compose.apis.yaml up -d --no-deps --wait app
```

프로필은 `ai,cloud` 순서이며 마지막 `cloud`가 DB `validate`·가져오기 OFF를 유지합니다. 코치·사진 분석·식당 검색·운동 영상과 Google 로그인을 활성화하지만 **RAG·임베딩·이미지 생성은 켜지 않습니다.** Google 로그인은 기존 공개 웹 클라이언트 ID를 사용합니다. 새 Android 패키지·서명에 맞는 Google OAuth 클라이언트 및 Android 지도 키 제한은 Google Cloud 콘솔에서 별도로 등록해야 합니다. 서버 Places 키에도 필요한 API와 서버 접근 제한을 확인하세요.

기능 활성화와 실제 외부 전송 동의는 별개입니다. 앱에서 건강 기록·사진을 분석하면 OpenAI 요청과 비용이 발생할 수 있으므로 사용자 동의를 유지하며, 검증에서 실제 API 호출을 하려면 별도 승인을 받습니다. 여기의 설정 검사는 앱 실행·외부 호출을 하지 않습니다. 공식 메뉴 JSON 연결은 별도 검수·읽기 전용 배치가 필요하며 이 overlay만으로 메뉴 자료가 추가되지는 않습니다.

커뮤니티 사진은 기존 MySQL blob에 저장되고 분석용 원본 사진은 영속 파일로 저장하지 않아 새 업로드 볼륨이 필요하지 않습니다. API overlay도 앱의 읽기 전용 파일 시스템과 기존 DB 볼륨을 유지합니다. 일상적인 업데이트에도 같은 Compose 파일 조합을 사용하고, 외부 기능을 끌 때는 API overlay를 제외해 앱 컨테이너만 다시 생성합니다. DB 볼륨이나 동의·기록을 삭제하지 마세요.

오프라인 설정 검증은 `python3 -B -m unittest discover -s deploy/tests -p test_compose_apis.py -v`로 실행합니다. 실제 키 파일 대신 새 임시 가상 파일만 사용해 플래그·프로필·secret 경로·DB 보호 설정을 확인하며 컨테이너 시작·DB·외부 API 요청은 하지 않습니다.

## 선택: 공식 메뉴 카탈로그 연결

메뉴 자료는 MySQL로 가져오거나 이미지에 넣지 않고, 승인·사실정보 검수를 거친 JSON 한 개만 읽기 전용 파일로 연결합니다. `compose.catalog.yaml`은 앱의 카탈로그 경로와 엄격 모드만 지정하며 기존 DB·API 키·로그인·건강 기록은 바꾸지 않습니다. 이 설정을 추가하는 것과 실제 AWS 적용 완료는 별개입니다.

먼저 독립 검사로 실제 현재 서울 날짜의 자료 버전·SHA-256·활성/보류/만료 건수를 확인하세요. 원문 검수 없이 확인일·만료일만 늘리거나 과거 `--as-of`로 배포 검사를 통과시키지 않습니다. `valid: true`는 형식 검증 결과이므로, `activePlaceMenuEntryCount + activeBrandMenuEntryCount`가 0보다 큰지도 확인해야 합니다. 일부 브랜드가 보류 중이면 활성 범위만 별도로 조회·카드 매핑을 검사하며 모든 브랜드 활성화를 강제하지 않습니다.

검증한 원본은 새 버전 디렉터리에 보관하고 기존 파일을 덮어쓰지 않습니다. 파일은 컨테이너 UID 10001이 읽을 수 있도록 `root:root / 0444`로 둡니다. 경로는 파일을 정확히 가리켜야 하며, 없을 때 빈 디렉터리를 자동 생성하지 않도록 `create_host_path: false`를 사용합니다. 검수 중이거나 만료된 항목은 삭제·변경하지 않고 기존 엄격 필터에서 제외합니다.

```bash
# 실제 검증한 새 버전 디렉터리와 현재 서버 주소로 바꿉니다. 아래 파일은 별도로 전달해야 합니다.
export MORROW_MENU_CATALOG_FILE=/opt/morrow/catalogs/실제_버전_ID/official-menu-catalog.json
export SITE_ADDRESS=실제_서버_공인_IPv4
docker compose -f deploy/compose.yaml -f deploy/compose.caddy-ip.yaml -f deploy/compose.apis.yaml -f deploy/compose.catalog.yaml up -d --no-deps --no-build --pull never --wait --wait-timeout 180 app
```

위 명령은 이미 외부 API를 연결한 공인 IP 구성의 예시입니다. 도메인 구성은 IP overlay만 제외하고, API를 사용하지 않는 구성은 API overlay만 제외합니다. 카탈로그 overlay 자체는 외부 AI·Google 호출을 켜지 않습니다. `APP_DINING_OFFICIALMENUCATALOG_CATALOGPATH`와 `APP_DINING_OFFICIALMENUCATALOG_DEVELOPMENTPREVIEWENABLED=false`는 Spring 설정 이름의 하이픈을 제거한 환경 변수입니다. cloud에서 개발용 미리보기는 사용하지 않습니다.

서버는 시작할 때 카탈로그를 스냅샷으로 읽으므로 새 버전 연결 뒤 앱 컨테이너만 다시 생성해야 합니다. DB·Caddy 재시작, 초기화 명령, schema 변경, APK 재빌드는 필요하지 않습니다. 컨테이너 안의 파일 해시·읽기 권한·엄격 카탈로그 조회와 `/healthz`를 확인하고, 실제 AI·주변 검색 검증은 별도 동의를 받은 경우에만 수행하세요. 연결 후에도 만료된 항목은 조회에서 제외됩니다.

이후 업데이트에도 같은 파일 조합과 `MORROW_MENU_CATALOG_FILE`을 유지합니다. 되돌릴 때는 보관한 이전 승인본의 경로로 바꾸거나 카탈로그 overlay를 제외한 뒤 앱만 다시 생성합니다. 만료 필터는 되돌리기에서도 유지되며 DB 볼륨·키·기록을 삭제하지 않습니다.

`python3 -B -m unittest discover -s deploy/tests -p test_compose_catalog.py -v`는 새 임시 가상 JSON·secret만 사용해 Compose 설정을 검사합니다. 실제 카탈로그·키·DB·AWS·외부 API를 읽거나 연결하지 않으며 컨테이너를 실행하지 않습니다.

### CloudShell에서 처음 연결할 때

이미 IP HTTPS·외부 API overlay로 실행 중인 서버에는 `scripts/deploy-menu-catalog.py`를 사용할 수 있습니다. 이 도구는 CloudShell의 기존 SSM 권한으로 **검수된 사실정보 JSON과 고정된 읽기 전용 설정만** 전달합니다. 자료·키·사진·건강 기록을 섞지 마세요. SSM은 명령 입력을 보관하므로 비밀 파일 전송용으로 사용하면 안 됩니다. 로컬 Chrome 로그인만으로는 이 도구가 AWS에 연결되지 않습니다.

검증한 원본 JSON, 해당 파일의 SHA-256, `compose.catalog.yaml`, 도구를 CloudShell에 준비한 후 아래 자리표시자를 실제 값으로 바꿉니다. 파일이 바뀌면 다시 검수하고 해시를 확인해야 합니다.

```bash
python3 deploy-menu-catalog.py \
  --catalog official-menu-catalog.json \
  --sha256 실제_검증한_SHA256 \
  --overlay-file compose.catalog.yaml \
  --instance-id 실제_인스턴스_ID \
  --region ap-southeast-2 \
  --compose-directory /opt/morrow/incoming/실제_32자리_ID/source \
  --confirm-preserve-data
```

도구는 기존 Compose 파일 세 개의 순서·실행 이미지가 예상과 같은지 확인하고, 새 디렉터리에 원본을 보관합니다. 실행 중인 이미지의 Java 검사기를 네트워크 없이 실행해 현재 날짜와 활성 메뉴를 검증한 뒤 앱만 재생성합니다. 빌드·이미지 다운로드·DB 초기화·키 변경은 하지 않습니다. 읽기 전용 마운트·설정 파일 조합·`/healthz` 확인에 실패하면 원래 앱 설정으로 되돌리기를 시도합니다. 완료 출력은 해시·검사 건수·파일 경로이며 식당 검색이나 외부 AI 요청은 수행하지 않습니다.

**첫 연결 전용**이라 이미 다른 카탈로그나 추가 overlay를 쓰는 서버에서는 중단합니다. 실패 후에는 현재 앱 상태를 확인하고 재시도하세요. 성공한 경우 출력의 `overlayFile`을 이후 업데이트의 네 번째 Compose 파일로 계속 사용합니다. 이 파일에는 실제 카탈로그 경로가 고정되어 있으므로 별도 경로 환경 변수가 필요하지 않습니다. 이전 파일은 삭제하지 않습니다. 오프라인 회귀 검사는 `python3 -B -m unittest discover -s deploy/tests -p test_deploy_menu_catalog.py -v`로 실행합니다. 이 검사는 모의 SSM·Docker만 사용하며 실제 적용 성공을 뜻하지 않습니다.

## 업데이트·중지·백업

같은 Compose 프로젝트 `morrow`와 볼륨을 유지한 채 새 이미지만 적용합니다. 최초 초기화는 다시 하지 않습니다. **2GB 서버에서는 실행 중 빌드를 겹치지 않도록 먼저 중지합니다. 업데이트 동안 서비스 중단이 발생합니다.** 중단이 어려우면 다른 환경에서 이미지를 빌드·검증해 전달하는 방식을 사용하세요.

```bash
export SITE_ADDRESS=api.example.com
docker compose -f deploy/compose.yaml stop --timeout 60
docker compose -f deploy/compose.yaml build app
docker compose -f deploy/compose.yaml up -d --wait app caddy
```

중지는 `docker compose -f deploy/compose.yaml stop`을 사용합니다. 기존 MySQL 볼륨과 비밀 파일을 유지하면 기록이 남습니다. **인스턴스·EBS·볼륨 삭제는 별개이며 기록을 잃을 수 있습니다.** 외부 공개 전에는 DB의 일관된 백업과 실제 복원 검증이 필요합니다. 실행 중인 MySQL 데이터 디렉터리를 단순 복사하지 마세요. 이 구성은 자동 백업·고가용성을 제공하지 않습니다.

Java 17 / MySQL 8.4 태그는 같은 계열의 패치를 따라가며 Caddy는 IP 인증서를 확인한 2.11.9를 명시합니다. 실제 운영 버전을 확정할 때는 검증한 이미지 digest를 고정하고, 보안 업데이트 후 재검증하세요. 2GB 단일 서버의 자원 제한은 시작점이며 부하와 디스크 사용량을 확인해 조정합니다.

`MORROW_STATE_DIR`은 격리 테스트에서 파일 위치만 바꾸기 위한 비밀이 아닌 설정입니다. 배포 기본값은 `/opt/morrow`입니다. Docker Desktop 검증용 가상 secret과 실제 서버 secret은 재사용하지 않습니다.

## 설계 근거

- [Docker Compose secrets](https://docs.docker.com/compose/how-tos/use-secrets/) / [파일 secret 권한 제한](https://docs.docker.com/reference/compose-file/services/#secrets)
- [Docker build context와 `.dockerignore`](https://docs.docker.com/build/concepts/context/)
- [Spring Boot PropertiesLauncher](https://docs.spring.io/spring-boot/specification/executable-jar/property-launcher.html)
- [MySQL 공식 이미지와 `_FILE` 환경 설정](https://hub.docker.com/_/mysql)
- [Temurin Java 컨테이너](https://adoptium.net/installation/containers)
- [Caddy 자동 HTTPS](https://caddyserver.com/docs/automatic-https)

## 격리 검사

`java deploy/tests/DockerContextAllowlistTest.java`는 가상 파일만 새 임시 디렉터리에 만들어 빌드 허용 목록을 검사합니다. 실제 로컬 설정·CSV·DB에는 접근하지 않습니다. 허용한 Java·공개 리소스는 포함되고, 로컬 설정·키·원본 CSV는 빌드 컨텍스트에서 제외되어야 합니다.
