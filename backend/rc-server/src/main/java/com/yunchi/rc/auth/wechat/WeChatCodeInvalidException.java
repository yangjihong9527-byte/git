package com.yunchi.rc.auth.wechat;

import com.yunchi.rc.common.exception.BizException;

public class WeChatCodeInvalidException extends BizException {
    public WeChatCodeInvalidException() {
        super(40100, "登录已失效");
    }
}
