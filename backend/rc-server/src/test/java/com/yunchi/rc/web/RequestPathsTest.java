package com.yunchi.rc.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class RequestPathsTest {

    @Test
    void decodesPercentEncodedPathSegments() {
        var request = new MockHttpServletRequest("GET", "/api/%61dmin/employees");
        request.setRequestURI("/api/%61dmin/employees");

        assertThat(RequestPaths.path(request)).isEqualTo("/api/admin/employees");
    }

    @Test
    void removesContextPath() {
        var request = new MockHttpServletRequest("GET", "/ctx/api/admin/employees");
        request.setContextPath("/ctx");
        request.setRequestURI("/ctx/api/admin/employees");

        assertThat(RequestPaths.path(request)).isEqualTo("/api/admin/employees");
    }

    @Test
    void removesSemicolonContent() {
        var request = new MockHttpServletRequest("GET", "/api/admin/employees;foo=1");
        request.setRequestURI("/api/admin/employees;foo=1");

        assertThat(RequestPaths.path(request)).isEqualTo("/api/admin/employees");
    }
}
