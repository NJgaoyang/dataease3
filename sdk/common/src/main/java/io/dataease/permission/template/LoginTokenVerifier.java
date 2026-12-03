package io.dataease.permission.template;

import jakarta.servlet.http.HttpServletRequest;

@FunctionalInterface
public interface LoginTokenVerifier {
    Long verify(String token, HttpServletRequest request);
}
