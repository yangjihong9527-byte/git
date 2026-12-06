package com.yunchi.rc.auth.wechat;

import com.yunchi.rc.common.exception.BizException;

public class WeChatUpstreamException extends BizException {
    public WeChatUpstreamException() {
        super(50000, "系统异常");
    }
}
