package com.yunchi.rc.auth;

import com.yunchi.rc.auth.wechat.WeChatAuthClient;
import com.yunchi.rc.auth.wechat.WeChatSession;
import com.yunchi.rc.auth.wechat.WeChatUpstreamException;
import com.yunchi.rc.common.exception.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

@Service
public final class UserAuthService {

    private final WeChatAuthClient client;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public UserAuthService(WeChatAuthClient client, JdbcTemplate jdbc,
                           PlatformTransactionManager transactionManager) {
        this.client = client;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public UserIdentity login(String jsCode) {
        if (!StringUtils.hasText(jsCode)) {
            throw new BizException(40001, "参数校验失败");
        }
        WeChatSession session = client.exchangeCode(jsCode);
        if (session == null || !StringUtils.hasText(session.openid())) {
            throw new WeChatUpstreamException();
        }
        return transaction.execute(status -> loginByOpenid(session.openid()));
    }

    private UserIdentity loginByOpenid(String openid) {
        jdbc.update("""
                INSERT INTO `user` (openid) VALUES (?)
                ON DUPLICATE KEY UPDATE id=LAST_INSERT_ID(id)
                """, openid);
        Long userId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        UserRow row = jdbc.queryForObject("SELECT status, token_version FROM `user` WHERE id=?",
                (result, index) -> new UserRow(result.getString("status"), result.getInt("token_version")),
                userId);
        if (row == null || !"ENABLED".equals(row.status())) {
            throw new BizException(40100, "登录已失效");
        }
        jdbc.update("UPDATE `user` SET last_login_at=CURRENT_TIMESTAMP WHERE id=?", userId);
        return new UserIdentity(userId, row.tokenVersion());
    }

    public record UserIdentity(long id, int tokenVersion) {
    }

    private record UserRow(String status, int tokenVersion) {
    }
}
