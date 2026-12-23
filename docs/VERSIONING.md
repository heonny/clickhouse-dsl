# Versioning

## 목표

이 프로젝트는 Maven Central release-only 배포를 기준으로 운영한다.  
즉, 저장소 안의 버전은 "다음에 실제 배포 가능한 release 버전"을 뜻한다.

## 규칙

- 버전 형식은 `MAJOR.MINOR.PATCH` 를 사용한다.
- `-SNAPSHOT` 버전은 사용하지 않는다.
- Git tag는 항상 `v` prefix를 사용한다.
  - 예: `v0.2.0`
- Git tag 버전과 [`../build.gradle`](../build.gradle)의 `version` 값은 반드시 같아야 한다.
- release tag를 만들기 전, README와 외부에 노출되는 버전 정보도 같은 release 기준으로 맞춘다.
- release 준비 시 `rg -n "0\\.1\\.4|0\\.1\\.5|<이전버전>|<새버전>" .` 같은 전역 검색으로 잔존 버전 문자열을 반드시 확인한다.
- 이미 push된 release tag는 수정하지 않고, 실수 시 다음 patch 버전으로 다시 release 한다.

## 증가 기준

- `PATCH`
  - 기존 API를 유지한 버그 수정
  - 문서 보완
  - 내부 validation 보강
  - 샘플/테스트 추가
- `MINOR`
  - 새로운 DSL 기능 추가
  - 새로운 ClickHouse 문법 지원 추가
  - 하위 호환 가능한 API 확장
- `MAJOR`
  - 공개 API 호환성 파괴
  - DSL 계약 또는 렌더링 규칙의 큰 변경

## 예시

- `0.1.0` 첫 공개 release
- `0.1.1` 안정성 및 문서 보강
- `0.1.2` JDBC fetch 경계, AI guide, README 구조 정리
- `0.1.5` debug SQL, pretty render, 동적 조건 helper, README/API 정합성 보강
- `0.1.6` JDK 25/Gradle 9 빌드 전환(산출물은 Java 17 유지), 테스트 의존성 취약점(CVE-2026-24400) 대응
- `0.2.0` SQL injection 경로 차단, 서버에서 실패하거나 Java 코드와 다르게 동작하던 렌더링 정정, 하위 쿼리 validation, 값 전달 규칙 확정, 실서버 실행 테스트 도입. 0.1.6과 결과가 달라지는 항목은 [`guide.md`](./guide.md#upgrading-from-016)에 정리
- `0.3.0` 실행기 계층 검토(`RenderedQuery` 기반 executor/JdbcTemplate 래퍼), 더 넓은 ClickHouse 문법 지원
- `1.0.0` 공개 API 안정화 선언

## 릴리즈 흐름

1. 다음 release 버전으로 [`../build.gradle`](../build.gradle)을 올린다.
2. README와 외부 노출 버전 정보를 함께 정리한다.
3. `rg -n "<이전버전>|<새버전>" README.md README.en.md docs build.gradle .github` 로 누락된 버전 표기가 없는지 확인한다.
4. 테스트와 문서를 정리한다.
5. commit 한다.
6. `v<version>` tag를 만든다.
7. `main`과 tag를 push 한다.
8. GitHub Actions가 Central release 배포를 수행한다.

자세한 실행 순서는 [`RELEASE.md`](./RELEASE.md)를 따른다.
