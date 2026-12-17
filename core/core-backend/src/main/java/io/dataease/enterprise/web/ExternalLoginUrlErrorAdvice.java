package io.dataease.enterprise.web;

import io.dataease.exception.GlobalExceptionHandler;
import io.dataease.i18n.Translator;
import io.dataease.result.ResultMessage;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/** Only adapt /url after the standard exception handler has classified and logged the failure. */
@RestControllerAdvice
public class ExternalLoginUrlErrorAdvice implements ResponseBodyAdvice<ResultMessage> {
    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return GlobalExceptionHandler.class.isAssignableFrom(returnType.getContainingClass());
    }

    @Override
    public ResultMessage beforeBodyWrite(ResultMessage error, MethodParameter returnType, MediaType mediaType,
                                         Class<? extends HttpMessageConverter<?>> converterType,
                                         ServerHttpRequest request, ServerHttpResponse response) {
        if (!(request instanceof ServletServerHttpRequest input)
                || !(response instanceof ServletServerHttpResponse output)
                || !(input.getServletRequest().getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE)
                        instanceof HandlerMethod handler)
                || handler.getMethod().getReturnType() != ExternalLoginServer.UrlResponse.class) {
            return error;
        }
        var servletResponse = output.getServletResponse();
        // A malformed JSON body can fail before the controller method runs.
        ExternalLoginServer.noStore(servletResponse);
        String key = switch (servletResponse.getStatus()) {
            // A deleted default organization can surface as 403 or 404 depending on the error contract.
            case 401, 403, 404 -> "i18n_report_url_denied";
            case 400, 415 -> "i18n_error_invalid_parameter";
            default -> "i18n_error_internal";
        };
        return new ExternalLoginServer.UrlResponse(error.getCode(), null, Translator.get(key));
    }
}
