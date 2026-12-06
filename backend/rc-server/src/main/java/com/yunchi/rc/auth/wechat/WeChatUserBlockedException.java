package com.yunchi.rc.auth.wechat;

import com.yunchi.rc.common.exception.BizException;

public class WeChatUserBlockedException extends BizException {
    public WeChatUserBlockedException() {
        super(50020, "登录受限，请联系客服");
    }
}
