# ADR-0020 M1 Redis 依赖边界与 token_version 权威源

- 日期：2026-12-10
- 状态：已接受（项目负责人确认 P1-1 修复方案）
- 决策人：项目负责人

## 背景

M1 审核发现两处 Redis 依赖问题：

1. `TokenRevocationService.requireCurrent()` 每次请求既查 Redis 又查数据库，Redis 缓存没有跳过数据库查询，却把 Redis 可用性变成了所有已认证请求的硬依赖；Redis 故障时 `JwtAuthFilter` 会把异常映射为 `50000`，导致读接口全部 500。
2. `PermissionCache` 直接抛出 Redis 异常，使权限查询在 Redis 故障时失败；但数据库才是权限的权威来源，缓存失败不应阻断授权判断。

登录失败计数、刷新令牌和员工/角色写幂等确实需要 Redis；这些场景继续 fail-closed。

## 决策

1. **token_version 以数据库为唯一权威**
   - 认证 Filter 每次请求查询 `user.token_version` 或 `sys_employee.token_version` 并与令牌声明比较。
   - 读取路径不再读写 Redis token-version 缓存。
   - 登出、撤销、禁用、改角色、改密仍在数据库递增 `token_version`；Redis 清理只作为撤销后的 best-effort 动作，失败只记 WARN。
2. **权限缓存是 best-effort**
   - `PermissionCache.get()` 在 Redis 异常或 JSON 损坏时返回 `null`，由 `PermissionService` 查询数据库。
   - `put()` 与 `evictEmployee()` 失败只记 WARN，不阻断请求。
   - 权限正确性由 `sys_employee_role`、`sys_role_permission`、角色版本和员工 tokenVersion 保证。
3. **保持 fail-closed 的 Redis 强依赖**
   - 登录失败计数：Redis 故障 → `50000`，不校验密码、不签发令牌。
   - 刷新令牌：Redis 故障 → `50000`。
   - 员工/角色写幂等：Redis 故障 → `50000`，不执行写。
   - 审计只写 MySQL，不依赖 Redis。
4. **可观测性**
   - 缓存读写/清理失败记录 WARN，包含操作类型；不得记录密码、token、权限明细以外的敏感数据。
   - 部署侧应对 WARN 设置告警，区分“读接口降级”和“登录/写接口不可用”。

## 备选方案

- **保留 token-version 短 TTL 缓存并跳过数据库**：会延迟禁用/改密/改角色的即时失效，违反 M1 AC 与 ADR-0017，否决。
- **所有已认证读接口也 fail-closed**：Redis 故障窗口全站不可用，审计报告 P1-1 已论证不可接受；否决。
- **引入熔断器/本地缓存**：当前规模不必要；后续可按 M8 可观测性统一评估。
- **权限缓存读取失败直接 50000**：数据库权威且可用时没有必要；否决。

## 影响

- Redis 故障的影响面收窄为：登录、刷新令牌、员工/角色写接口；普通已认证读接口继续工作。
- 每个认证请求仍查询一次数据库；这是“即时撤销”的既有成本，不因移除缓存而增加。
- 旧版本写入的 `auth:token-version:*` 键会在原 TTL 内自然过期，不需要迁移。
- `PermissionCache` 的 WARN 日志在 Redis 长时间故障时可能较多，部署侧需评估日志量并配置告警。
- 不改变任何接口契约、DDL 或令牌格式。

## 回滚方式

恢复 `TokenRevocationService` 的 Redis 读写与 `PermissionCache` 的抛错行为即可；数据库仍有权威版本，回滚不会造成权限放宽。若恢复缓存，必须同时接受“Redis 故障导致读接口 500”的可用性风险，并在契约中写明。

## 验证记录

- 2026-12-10：`PermissionCacheTest` 覆盖 Redis 读失败回退、写失败不抛、清理失败不抛；`TokenRevocationServiceTest` 验证 tokenVersion 校验不触碰 Redis、禁用/删除拒绝、eviction 失败不阻断。
- 2026-12-10：`PermissionServiceTest` 增加 Redis 不可用时从数据库返回正确权限的用例。
- 2026-12-10：默认测试与 M1 集成测试复跑通过，详见审核报告第 11 节。
