package com.resort.adapter;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;

/**
 * 支付宝开放平台的 RSA2 签名与验签（纯 JDK 实现，不引第三方 SDK）。
 *
 * 两条规则的差别很容易搞错（支付宝文档）：
 *  - **请求签名**：除 `sign` 外的非空参数全部参与，`sign_type` 参与。
 *  - **异步通知验签**：除 `sign` **和 `sign_type`** 外的非空参数参与。
 *
 * 参数按 key 的字典序拼成 `k1=v1&k2=v2`，用 SHA256withRSA 签名，Base64 编码。
 * 密钥格式：私钥 PKCS#8（`-----BEGIN PRIVATE KEY-----` 或纯 Base64），公钥 X.509。
 */
final class AlipaySignature {

    private static final String SIGN_ALGORITHM = "SHA256withRSA";

    private AlipaySignature() {
    }

    /** 待签名串：`sign` 总是排除；`sign_type` 由调用方决定是否排除。 */
    static String buildSignContent(Map<String, String> params, boolean excludeSignType) {
        TreeMap<String, String> sorted = new TreeMap<String, String>();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (value == null || value.isEmpty() || "sign".equals(key)) {
                continue;
            }
            if (excludeSignType && "sign_type".equals(key)) {
                continue;
            }
            sorted.put(key, value);
        }
        StringBuilder content = new StringBuilder();
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            if (content.length() > 0) {
                content.append('&');
            }
            content.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return content.toString();
    }

    /** 请求签名：`sign_type` 参与。 */
    static String signRequest(Map<String, String> params, PrivateKey privateKey) {
        return sign(buildSignContent(params, false), privateKey);
    }

    /** 异步通知验签：`sign_type` 不参与。 */
    static boolean verifyNotification(Map<String, String> params, PublicKey publicKey) {
        String sign = params.get("sign");
        if (sign == null || sign.isEmpty()) {
            return false;
        }
        return verify(buildSignContent(params, true), sign, publicKey);
    }

    static String sign(String content, PrivateKey privateKey) {
        try {
            Signature signature = Signature.getInstance(SIGN_ALGORITHM);
            signature.initSign(privateKey);
            signature.update(content.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (Exception e) {
            throw new IllegalStateException("支付宝签名失败：" + e.getMessage(), e);
        }
    }

    static boolean verify(String content, String base64Sign, PublicKey publicKey) {
        try {
            Signature signature = Signature.getInstance(SIGN_ALGORITHM);
            signature.initVerify(publicKey);
            signature.update(content.getBytes(StandardCharsets.UTF_8));
            return signature.verify(Base64.getDecoder().decode(base64Sign));
        } catch (Exception e) {
            // 签名字符串非法、密钥不匹配等一律视为「验签不通过」，不抛出
            return false;
        }
    }

    static PrivateKey parsePrivateKey(String text) {
        try {
            KeyFactory factory = KeyFactory.getInstance("RSA");
            return factory.generatePrivate(new PKCS8EncodedKeySpec(decodePem(text)));
        } catch (Exception e) {
            throw new IllegalStateException("支付宝私钥解析失败（需要 PKCS#8 格式）：" + e.getMessage(), e);
        }
    }

    static PublicKey parsePublicKey(String text) {
        try {
            KeyFactory factory = KeyFactory.getInstance("RSA");
            return factory.generatePublic(new X509EncodedKeySpec(decodePem(text)));
        } catch (Exception e) {
            throw new IllegalStateException("支付宝公钥解析失败（需要 X.509 格式）：" + e.getMessage(), e);
        }
    }

    /** 去掉 PEM 头尾与所有空白，得到纯 Base64。 */
    private static byte[] decodePem(String text) {
        if (text == null) {
            throw new IllegalArgumentException("密钥为空");
        }
        String cleaned = text
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(cleaned);
    }
}
