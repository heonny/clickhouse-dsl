# Security Policy

[English](#english)

## 지원 버전

보안 수정은 최신 릴리스에 이어지는 새 버전으로 배포합니다. 이전 버전에는 따로 백포트하지 않으므로 Maven Central의 최신 버전을 사용해 주세요.

| 버전 | 보안 수정 |
|------|-----------|
| `0.1.x`의 최신 릴리스 | 지원 |
| 그보다 이전 릴리스 | 지원하지 않음 |

## 취약점 신고

취약점으로 의심되는 내용은 공개 이슈, Pull Request, Discussion에 올리지 말고 GitHub의 비공개 신고 기능으로 알려 주세요.

1. 저장소의 [Security 탭](https://github.com/heonny/clickhouse-dsl/security)을 엽니다.
2. **Report a vulnerability**를 눌러 [신고 양식](https://github.com/heonny/clickhouse-dsl/security/advisories/new)을 작성합니다.

신고에는 아래 내용을 포함해 주세요.

- 사용한 `clickhouse-dsl` 버전과 Java 버전
- 문제를 재현하는 최소한의 코드
- 렌더링된 SQL과 기대한 결과
- 예상되는 영향

실제 운영 데이터와 인증 정보는 빼고 보내 주세요.

## 응답 기대 시간

| 단계 | 목표 |
|------|------|
| 접수 확인 | 신고 후 7일 이내 |
| 초기 판단 공유 | 신고 후 14일 이내 |

위 시간은 목표이며 보장된 SLA가 아닙니다. 수정 일정은 심각도와 수정 범위에 따라 신고자와 협의합니다. 수정 버전을 배포할 때까지 세부 내용을 공개하지 말아 주세요.

안전한 사용법은 [README의 Security 절](./README.md#security)에 있습니다.

## English

### Supported versions

Security fixes ship in a new version that follows the latest release. They are not backported to earlier versions, so please use the latest version on Maven Central.

| Version | Security fixes |
|---------|----------------|
| Latest `0.1.x` release | Supported |
| Any earlier release | Not supported |

### Reporting a vulnerability

Please do not post a suspected vulnerability in a public issue, pull request, or discussion. Use GitHub's private reporting instead.

1. Open the repository's [Security tab](https://github.com/heonny/clickhouse-dsl/security).
2. Select **Report a vulnerability** and fill in the [report form](https://github.com/heonny/clickhouse-dsl/security/advisories/new).

Please include:

- the `clickhouse-dsl` and Java versions you used
- the smallest code sample that reproduces the problem
- the rendered SQL and the result you expected
- the impact you foresee

Leave out production data and credentials.

### Response targets

| Step | Target |
|------|--------|
| Acknowledgement | Within 7 days of the report |
| Initial assessment | Within 14 days of the report |

These are targets, not a guaranteed SLA. The fix schedule is agreed with the reporter based on severity and the scope of the change. Please keep the details private until a fixed version is released.

For safe usage, see the [Security section of the README](./README.en.md#security).
