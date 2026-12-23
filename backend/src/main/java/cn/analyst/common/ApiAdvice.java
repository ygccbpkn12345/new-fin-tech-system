package cn.analyst.common;

import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.core.MethodParameter;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.server.*;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class ApiAdvice implements ResponseBodyAdvice<Object> {

  public boolean supports(
    MethodParameter p,
    Class<? extends HttpMessageConverter<?>> c
  ) {
    return p.getContainingClass().getPackageName().startsWith("cn.analyst");
  }

  public Object beforeBodyWrite(
    Object body,
    MethodParameter p,
    MediaType type,
    Class<? extends HttpMessageConverter<?>> c,
    ServerHttpRequest req,
    ServerHttpResponse response
  ) {
    if (
      body == null ||
      body instanceof byte[] ||
      (body instanceof Map<?, ?> m && m.containsKey("requestId"))
    ) return body;
    if (
      type != null && type.isCompatibleWith(MediaType.TEXT_EVENT_STREAM)
    ) return body;
    String id = UUID.randomUUID().toString();
    response.getHeaders().set("X-Request-ID", id);
    return Json.obj(
      "code",
      "OK",
      "message",
      "成功",
      "data",
      Json.publicValue(Json.M.valueToTree(body)),
      "requestId",
      id,
      "timestamp",
      Json.now()
    );
  }

  @ExceptionHandler(ApiException.class)
  ResponseEntity<Object> known(ApiException e) {
    return error(e.status, e.code, e.getMessage());
  }

  @ExceptionHandler(MaxUploadSizeExceededException.class)
  ResponseEntity<Object> large(Exception e) {
    return error(413, "UPLOAD_TOO_LARGE", "文件不能超过20MiB");
  }

  @ExceptionHandler(
    {
      HttpMessageNotReadableException.class,
      ServletRequestBindingException.class,
      MethodArgumentTypeMismatchException.class,
    }
  )
  ResponseEntity<Object> bad(Exception e) {
    return error(400, "INVALID_REQUEST", "请求格式、参数或请求头不正确");
  }

  @ExceptionHandler(NoResourceFoundException.class)
  ResponseEntity<Object> notFound(Exception e) {
    return error(404, "RESOURCE_NOT_FOUND", "接口不存在");
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<Object> unexpected(Exception e) {
    org.slf4j.LoggerFactory.getLogger(getClass()).error(
      "Unhandled {}",
      e.getClass().getName()
    );
    return error(500, "INTERNAL_ERROR", "内部处理失败，请通过requestId排查");
  }

  private ResponseEntity<Object> error(
    int status,
    String code,
    String message
  ) {
    String id = UUID.randomUUID().toString();
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("code", code);
    body.put("message", message);
    body.put("data", null);
    body.put("requestId", id);
    body.put("timestamp", Json.now());
    body.put("errors", List.of());
    return ResponseEntity.status(status)
      .contentType(MediaType.APPLICATION_JSON)
      .header("X-Request-ID", id)
      .body(body);
  }
}
