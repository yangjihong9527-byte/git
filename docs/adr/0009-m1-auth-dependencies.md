# ADR-0009 M1 认证依赖：JWT 库与密码哈希

- 日期：2026-12-02
- 状态：已接受（2026-12-02 按提议批准）
- 决策人：项目负责人（2026-12-02 批准）

## 背景

M1 需要两项目前 POM 中没有的能力：

- 签发与校验 JWT（D7）。VIBE 6.1 禁止手写签名，D7 要求从 jjwt 或 nimbus-jose-jwt 中评估。
- 员工密码 bcrypt 哈希（D8）。SRS §10.3 要求 bcrypt；D8 优先评估 `spring-security-crypto` 的 `BCryptPasswordEncoder`，但不得引入 Spring Security 全家桶。

VIBE 6.2 要求新增依赖同时满足：现有依赖无法满足、版本明确、许可证合规、PR 写明理由/影响/替代方案、技术负责人批准、更新依赖清单。

## 已核实事实（2026-12-02）

| 候选 | 版本 | 许可证 | 必需传递依赖 | OSV 已知漏洞 |
| --- | --- | --- | --- | --- |
| `io.jsonwebtoken:jjwt-api` | 0.13.0（2025-08） | Apache-2.0 | 无 | 无 |
| `io.jsonwebtoken:jjwt-impl`（runtime） | 0.13.0 | Apache-2.0 | `jjwt-api` | 无 |
| `io.jsonwebtoken:jjwt-jackson`（runtime） | 0.13.0 | Apache-2.0 | `jjwt-api`、`jackson-databind`（Boot 已管理） | 无 |
| `com.nimbusds:nimbus-jose-jwt` | 10.11（2026-11-27） | Apache-2.0 | 无；BouncyCastle/Tink 均为 optional | 无 |
| `org.springframework.security:spring-security-crypto` | 6.3.10（Boot 3.3.13 BOM 管理） | Apache-2.0 | 无 | 无 |
| `at.favre.lib:bcrypt`（备选） | 0.10.2（2023-02） | 以 POM 复核为准（项目声明 Apache-2.0） | 无 | 无 |

核实方式：Maven Central 元数据与 POM、OSV `Maven` 生态查询。OSV 结果只代表查询时点，不替代上线前的依赖扫描。

## 决策

### JWT：采用 jjwt 0.13.0

```xml
<dependency>
    <groupId>io.jsonwebtoken</groupId>
    <artifactId>jjwt-api</artifactId>
    <version>0.13.0</version>
</dependency>
<dependency>
    <groupId>io.jsonwebtoken</groupId>
    <artifactId>jjwt-impl</artifactId>
    <version>0.13.0</version>
    <scope>runtime</scope>
</dependency>
<dependency>
    <groupId>io.jsonwebtoken</groupId>
    <artifactId>jjwt-jackson</artifactId>
    <version>0.13.0</version>
    <scope>runtime</scope>
</dependency>
```

理由：

- `Jwts.parser().verifyWith(key).build().parseSignedClaims(token)` 默认校验签名与过期时间，比 Nimbus 的底层 `SignedJWT` + 手工校验更少误用空间。
- 声明的传递依赖只有 `jackson-databind`，Boot 已统一管理，不引入新版本线。
- Java 目标版本 8，运行于 JDK 17 无兼容问题。

不选 nimbus-jose-jwt 的原因：单 jar、依赖面更小，但校验过期、签发者等需手工组合；在本项目只需要 HS256/RS256 签发的场景下，收益不足以抵消误用风险。若后续需要 JWE/JWK 或多算法协商，再以新 ADR 切换。

### 密码哈希：采用 `spring-security-crypto` 6.3.10（Boot BOM 管理）

```xml
<dependency>
    <groupId>org.springframework.security</groupId>
    <artifactId>spring-security-crypto</artifactId>
</dependency>
```

理由：

- 只引入 crypto 工具包，不含 `spring-security-web`、`spring-security-config`、过滤器链或自动配置。
- 版本由 Boot 3.3.13 BOM 托管，不在 POM 手写版本。
- 零必需传递依赖；`BCryptPasswordEncoder(12)` 与 SRS 的 bcrypt 要求一致。

红线确认：VIBE 6.1 禁止“Spring Security 全家桶”，本方案只取 `spring-security-crypto` 单模块。**须技术负责人明确认可此口径**；若不认可，改用备选方案。

备选：`at.favre.lib:bcrypt` 0.10.2，Apache-2.0（批准前以 POM 复核），零必需依赖。代价是新增一个 2023 年后未再发布的第三方库，且需自行封装 `BCrypt.withDefaults().hashToString(12, chars)`。

## 落地方式（已批准，待实现）

1. 只改 `backend/rc-server/pom.xml`，不新增 Maven 子模块，不改父 POM 的 Boot 版本。
2. 执行 `mvn dependency:tree`，确认：
   - 只有 `jjwt-api`、`jjwt-impl`、`jjwt-jackson`、`jackson-databind` 和 `spring-security-crypto`；
   - 不出现 `spring-security-web`、`spring-security-config`、`spring-security-core`；
   - 版本分别为 0.13.0、6.3.10（后者由 BOM 解析）。
3. 记录依赖树与许可证到本 ADR 的“验证记录”，再进入 M1-T1/T2 编码。
4. 密钥注入、轮换与刷新令牌形态仍按 D2；员工即时禁用仍按 D3；本 ADR 不替代 D2/D3。

## 备选方案

- **nimbus-jose-jwt 10.11**：可行，单 jar、无必需传递依赖；因手工校验面更大被否，保留为后续 JWE/JWK 需求的备选。
- **手写 HMAC-SHA256 签名**：违反 VIBE 6.1，且容易漏掉过期、算法混淆与常量时间比较。被否。
- **引入 `spring-boot-starter-security`**：会自动装配过滤器链和默认登录页，属于全家桶，与“轻量 JWT Filter”方向冲突。被否。
- **`org.mindrot:jbcrypt` 0.4**：ISC 许可证、维护停滞，API 旧。被否。
- **明文或 SHA-256 存密码**：违反 SRS 10.3。被否。

## 影响

- `rc-server` 增加 4 个坐标（3 个 jjwt + 1 个 crypto），均由本 ADR 记录。
- 新增依赖后，M1-T1/T2 才具备签发/校验令牌与校验密码的实现条件。
- JWT 算法、密钥来源与轮换仍待 D2；登录锁定仍待 D12；密码复杂度仍归 M9。
- 依赖变更须在 PR 中附 `dependency:tree` 输出与许可证说明。

## 回滚方式

移除上述依赖并恢复 `pom.xml` 即可；本 ADR 不涉及数据库或运行时数据。若已签发令牌，切换库时须同时更换签名密钥或等待令牌过期，避免新旧实现校验差异。

## 验证记录

- 2026-12-02：通过 Maven Central 元数据/POM 核实版本与许可证；通过 OSV 查询上述精确版本，均无已知漏洞。
- 2026-12-06：`rc-server` 已按决策加入 3 个 jjwt 坐标与 `spring-security-crypto`；crypto 版本由 Boot 3.3.13 BOM 管理。使用 IDEA 内置 Maven 3.9.2、JBR 17 运行 `mvn -B -f backend/pom.xml -pl rc-server -am dependency:tree -Dincludes=io.jsonwebtoken:*,org.springframework.security:* -DoutputType=text`，`BUILD SUCCESS`。依赖树仅列出 `jjwt-api/impl/jackson:0.13.0` 和 `spring-security-crypto:6.3.10`，没有 `spring-security-web/config/core`。
- `at.favre.lib:bcrypt` 的许可证仍需在批准前从其 POM 或 jar 内 LICENSE 复核。
