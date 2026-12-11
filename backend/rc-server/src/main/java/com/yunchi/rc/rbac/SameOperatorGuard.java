package com.yunchi.rc.rbac;

import com.yunchi.rc.common.exception.BizException;
import org.springframework.stereotype.Component;

/**
 * M1 双人复核最小原语：申请人与审批人不得为同一人。
 * 完整申请/审批/执行流程归 M6，本类不承载业务流程。
 */
@Component
public class SameOperatorGuard {

    public void requireDifferent(long applicantId, long approverId) {
        if (applicantId == approverId) {
            throw new BizException(40908, "双人复核不通过");
        }
    }
}
