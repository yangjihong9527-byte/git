package com.yunchi.rc.rbac;

import com.yunchi.rc.common.exception.BizException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SameOperatorGuardTest {
    private final SameOperatorGuard guard = new SameOperatorGuard();

    @Test
    void rejectsSameOperatorWith40908() {
        assertThatThrownBy(() -> guard.requireDifferent(7L, 7L))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(40908));
    }

    @Test
    void allowsDifferentOperators() {
        assertThatCode(() -> guard.requireDifferent(7L, 8L))
                .doesNotThrowAnyException();
    }
}
