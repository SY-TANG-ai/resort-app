# -*- coding: utf-8 -*-
"""
check_javac.py —— 不依赖 Maven / 网络的 Java 源码静态检查。

背景：本机可能只有 Java 11、没有 mvn、~/.m2 里也没有 Spring Boot 依赖，
      此时 `mvn test` 跑不起来，但「我写的代码至少能不能编译」仍然应该每天知道。

做法：在临时目录生成一批最小的 Spring / JUnit 注解桩（只补类型，不含行为），
      和工程全部 main + test 源码一起交给 javac 编译。
      能查出的：语法错误、拼写错的类名/方法名、参数类型不匹配、缺 import。
      查不出的：Spring 运行时行为、Bean 注入是否成立、端点是否真的可达。

桩文件只在临时目录，不写进工程，不参与实际运行。
装好 Java 17 + Maven 后，请改用 `mvn test`，本脚本只作补充。

用法（在 resort-app 根目录）：
    python tools/check_javac.py
退出码 0 = 编译通过；非 0 = 有编译错误，看 stderr。
"""
import glob
import os
import shutil
import subprocess
import sys
import tempfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

# 只补类型，不实现任何行为；方法签名与工程里实际用到的调用保持一致。
STUBS = {
    "org/springframework/boot/SpringApplication.java": """package org.springframework.boot;
public class SpringApplication { public static void run(Class<?> c, String[] args) {} }
""",
    "org/springframework/boot/autoconfigure/SpringBootApplication.java": """package org.springframework.boot.autoconfigure;
public @interface SpringBootApplication {}
""",
    "org/springframework/stereotype/Service.java": """package org.springframework.stereotype;
public @interface Service {}
""",
    "org/springframework/beans/factory/annotation/Autowired.java": """package org.springframework.beans.factory.annotation;
public @interface Autowired {}
""",
    "org/springframework/web/bind/annotation/RestController.java": """package org.springframework.web.bind.annotation;
public @interface RestController {}
""",
    "org/springframework/web/bind/annotation/GetMapping.java": """package org.springframework.web.bind.annotation;
public @interface GetMapping { String value() default ""; }
""",
    "org/springframework/web/bind/annotation/PostMapping.java": """package org.springframework.web.bind.annotation;
public @interface PostMapping { String value() default ""; }
""",
    "org/springframework/web/bind/annotation/PatchMapping.java": """package org.springframework.web.bind.annotation;
public @interface PatchMapping { String value() default ""; }
""",
    "org/springframework/web/bind/annotation/PathVariable.java": """package org.springframework.web.bind.annotation;
public @interface PathVariable { String value() default ""; }
""",
    "org/springframework/web/bind/annotation/RequestBody.java": """package org.springframework.web.bind.annotation;
public @interface RequestBody { boolean required() default true; }
""",
    "org/springframework/web/bind/annotation/RequestParam.java": """package org.springframework.web.bind.annotation;
public @interface RequestParam {
  String name() default ""; boolean required() default true; String defaultValue() default "";
}
""",
    "org/springframework/web/bind/annotation/RestControllerAdvice.java": """package org.springframework.web.bind.annotation;
public @interface RestControllerAdvice {}
""",
    "org/springframework/web/bind/annotation/ExceptionHandler.java": """package org.springframework.web.bind.annotation;
public @interface ExceptionHandler { Class<?>[] value() default {}; }
""",
    "org/springframework/http/HttpEntity.java": """package org.springframework.http;
public class HttpEntity<T> { public HttpEntity(T body) {} }
""",
    "org/springframework/http/HttpMethod.java": """package org.springframework.http;
public enum HttpMethod { GET, POST, PATCH, PUT, DELETE }
""",
    "org/springframework/http/HttpStatusCode.java": """package org.springframework.http;
public interface HttpStatusCode { int value(); }
""",
    "org/springframework/http/ResponseEntity.java": """package org.springframework.http;
public class ResponseEntity<T> {
  public HttpStatusCode getStatusCode() { return null; }
  public T getBody() { return null; }
}
""",
    "org/springframework/boot/test/web/client/TestRestTemplate.java": """package org.springframework.boot.test.web.client;
import org.springframework.http.*;
public class TestRestTemplate {
  public <T> ResponseEntity<T> exchange(String url, HttpMethod m, HttpEntity<?> e, Class<T> t) { return null; }
  public <T> ResponseEntity<T> getForEntity(String url, Class<T> t) { return null; }
}
""",
    "org/springframework/boot/test/context/SpringBootTest.java": """package org.springframework.boot.test.context;
public @interface SpringBootTest {
  WebEnvironment webEnvironment() default WebEnvironment.MOCK;
  enum WebEnvironment { MOCK, RANDOM_PORT, DEFINED_PORT, NONE }
}
""",
    "org/junit/jupiter/api/Test.java": """package org.junit.jupiter.api;
public @interface Test {}
""",
    "org/junit/jupiter/api/function/Executable.java": """package org.junit.jupiter.api.function;
public interface Executable { void execute() throws Throwable; }
""",
    "org/junit/jupiter/api/Assertions.java": """package org.junit.jupiter.api;
import org.junit.jupiter.api.function.Executable;
public class Assertions {
  public static void assertEquals(Object a, Object b) {}
  public static void assertEquals(Object a, Object b, String m) {}
  public static void assertNotNull(Object a) {}
  public static void assertNotNull(Object a, String m) {}
  public static void assertNull(Object a) {}
  public static void assertNull(Object a, String m) {}
  public static void assertTrue(boolean b) {}
  public static void assertTrue(boolean b, String m) {}
  public static <T extends Throwable> T assertThrows(Class<T> c, Executable e) { return null; }
}
""",
}


def main():
    tmp = tempfile.mkdtemp(prefix="resort_javac_")
    try:
        out = os.path.join(tmp, "out")
        os.makedirs(out)
        files = []
        for rel, code in STUBS.items():
            p = os.path.join(tmp, "stub", rel)
            os.makedirs(os.path.dirname(p), exist_ok=True)
            with open(p, "w", encoding="utf-8") as f:
                f.write(code)
            files.append(p)

        sources = []
        for pattern in ("src/main/java/**/*.java", "src/test/java/**/*.java"):
            sources.extend(glob.glob(os.path.join(ROOT, pattern), recursive=True))
        files.extend(sources)
        print("javac 输入：%d 个工程源码 + %d 个临时注解桩" % (len(sources), len(STUBS)))

        r = subprocess.run(
            ["javac", "-encoding", "UTF-8", "-d", out] + files,
            capture_output=True, text=True,
        )
        if r.stdout.strip():
            print(r.stdout.strip()[:3000])
        if r.stderr.strip():
            print(r.stderr.strip()[:6000])
        if r.returncode == 0:
            print("COMPILE OK —— 全部 main + test 源码语法与类型引用检查通过")
            print("注意：这只是静态编译检查，不代表 Spring 运行时能启动；装好 Maven 后请跑 mvn test。")
        else:
            print("COMPILE FAILED —— 先修上面的错误再提交")
        return r.returncode
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    sys.exit(main())
