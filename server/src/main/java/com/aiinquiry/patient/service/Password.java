package com.aiinquiry.patient.service;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 口令摘要。
 *
 * 没有引 spring-security：整个项目只用得到「加盐哈希」和「校验」两件事，
 * 为它拉一个框架进来不划算，更麻烦的是会让人误以为这里已经做了完整的认证授权 —— 并没有。
 *
 * 存储格式：pbkdf2$迭代次数$盐$摘要，后两段 Base64。
 * 迭代次数写进串里，将来调高强度时旧密码照样能校验，不必强制所有人重设。
 */
public final class Password {

    private static final String PREFIX = "pbkdf2";
    private static final String ALGO = "PBKDF2WithHmacSHA256";
    private static final int ITERATIONS = 120_000;
    private static final int SALT_BYTES = 16;
    private static final int KEY_BITS = 256;

    private Password() {
    }

    public static String hash(String raw) {
        byte[] salt = new byte[SALT_BYTES];
        new SecureRandom().nextBytes(salt);
        byte[] dk = derive(raw, salt, ITERATIONS);
        Base64.Encoder b64 = Base64.getEncoder();
        return PREFIX + "$" + ITERATIONS + "$" + b64.encodeToString(salt) + "$" + b64.encodeToString(dk);
    }

    /** 摘要串坏了、算法换过，一律按校验失败处理，不抛异常给上层 */
    public static boolean matches(String raw, String stored) {
        if (raw == null || stored == null) {
            return false;
        }
        String[] p = stored.split("\\$");
        if (p.length != 4 || !PREFIX.equals(p[0])) {
            return false;
        }
        try {
            int iterations = Integer.parseInt(p[1]);
            byte[] salt = Base64.getDecoder().decode(p[2]);
            byte[] expect = Base64.getDecoder().decode(p[3]);
            return MessageDigest.isEqual(expect, derive(raw, salt, iterations));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static byte[] derive(String raw, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(raw.toCharArray(), salt, iterations, KEY_BITS);
            return SecretKeyFactory.getInstance(ALGO).generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException("口令摘要计算失败", e);
        }
    }
}
