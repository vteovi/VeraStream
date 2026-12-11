package com.github.tvbox.osc.util.js;

import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

import javax.crypto.Cipher;

/**
 * RSA 加解密工具：drpy 脚本里的 rsaEncrypt / rsaDecrypt 直接调到。
 * 移植自 TVBox，Base64 换成 Android 平台实现，其余逻辑保持一致。
 */
public class RSAEncrypt {

    private static final String TAG = "RSAEncrypt";

    /** 标准 jdk 填充方式：算法/工作模式/填充方式。 */
    public static final String ECB_PKCS1_PADDING = "RSA/ECB/PKCS1Padding";

    public static final String KEY_ALGORITHM = "RSA";

    private static final int MAX_ENCRYPT_BLOCK = 117;
    private static final int MAX_DECRYPT_BLOCK = 128;

    public static String encryptByPublicKey(String data, String pubKey, int mlong, boolean block) {
        return encryptByPublicKey(data, pubKey, ECB_PKCS1_PADDING, mlong, block);
    }

    public static String encryptByPublicKey(String data, String pubKey, String config, int mlong, boolean block) {
        try {
            byte[] bytes = data.getBytes("UTF-8");
            Cipher cipher = Cipher.getInstance(config);
            RSAPublicKey key = (RSAPublicKey) getPublicKey(pubKey);
            cipher.init(Cipher.ENCRYPT_MODE, key);
            if (mlong == 1) return base64Encode(cipher.doFinal(bytes));
            int blockLength = block ? key.getModulus().bitLength() / 8 - 11 : MAX_ENCRYPT_BLOCK;
            return base64Encode(doFinal(cipher, bytes, blockLength));
        } catch (Exception e) {
            handleException(e);
        }
        return null;
    }

    public static String decryptByPrivateKey(String encryptBase64Data, String prvKey, int mlong, boolean block) {
        return decryptByPrivateKey(encryptBase64Data, prvKey, ECB_PKCS1_PADDING, mlong, block);
    }

    public static String decryptByPrivateKey(String encryptBase64Data, String prvKey, String config, int mlong, boolean block) {
        try {
            byte[] encrypted = base64Decode(encryptBase64Data);
            Cipher cipher = Cipher.getInstance(config);
            RSAPrivateKey key = (RSAPrivateKey) getPrivateKey(prvKey);
            cipher.init(Cipher.DECRYPT_MODE, key);
            if (mlong == 1) return new String(cipher.doFinal(encrypted));
            int blockLength = block ? key.getModulus().bitLength() / 8 : MAX_DECRYPT_BLOCK;
            return new String(doFinal(cipher, encrypted, blockLength), "UTF-8");
        } catch (Exception e) {
            handleException(e);
        }
        return null;
    }

    public static String encryptByPrivateKey(String data, String prvKey, int mlong, boolean block) {
        return encryptByPrivateKey(data, prvKey, ECB_PKCS1_PADDING, mlong, block);
    }

    public static String encryptByPrivateKey(String data, String prvKey, String config, int mlong, boolean block) {
        try {
            byte[] bytes = data.getBytes("UTF-8");
            Cipher cipher = Cipher.getInstance(config);
            RSAPrivateKey key = (RSAPrivateKey) getPrivateKey(prvKey);
            cipher.init(Cipher.ENCRYPT_MODE, key);
            if (mlong == 1) return base64Encode(cipher.doFinal(bytes));
            int blockLength = block ? key.getModulus().bitLength() / 8 - 11 : MAX_ENCRYPT_BLOCK;
            return base64Encode(doFinal(cipher, bytes, blockLength));
        } catch (Exception e) {
            handleException(e);
        }
        return null;
    }

    public static String decryptByPublicKey(String encryptBase64Data, String pubKey, int mlong, boolean block) {
        return decryptByPublicKey(encryptBase64Data, pubKey, ECB_PKCS1_PADDING, mlong, block);
    }

    public static String decryptByPublicKey(String encryptBase64Data, String pubKey, String config, int mlong, boolean block) {
        try {
            byte[] encrypted = base64Decode(encryptBase64Data);
            Cipher cipher = Cipher.getInstance(config);
            RSAPublicKey key = (RSAPublicKey) getPublicKey(pubKey);
            cipher.init(Cipher.DECRYPT_MODE, key);
            if (mlong == 1) return new String(cipher.doFinal(encrypted));
            int blockLength = block ? key.getModulus().bitLength() / 8 : MAX_DECRYPT_BLOCK;
            return new String(doFinal(cipher, encrypted, blockLength), "UTF-8");
        } catch (Exception e) {
            handleException(e);
        }
        return null;
    }

    private static PublicKey getPublicKey(String pubKey) throws Exception {
        String key = pubKey.replaceAll("\r\n", "").replaceAll("\n", "")
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "");
        return KeyFactory.getInstance(KEY_ALGORITHM)
                .generatePublic(new X509EncodedKeySpec(base64Decode(key)));
    }

    private static PrivateKey getPrivateKey(String prvKey) throws Exception {
        String key = prvKey.replaceAll("\r\n", "").replaceAll("\n", "")
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "");
        return KeyFactory.getInstance(KEY_ALGORITHM)
                .generatePrivate(new PKCS8EncodedKeySpec(base64Decode(key)));
    }

    /** 按块长分段加解密，最后拼回一整段。 */
    private static byte[] doFinal(Cipher cipher, byte[] input, int blockLength) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        int offset = 0;
        while (input.length - offset > 0) {
            int length = Math.min(input.length - offset, blockLength);
            output.write(cipher.doFinal(input, offset, length));
            offset += length;
        }
        return output.toByteArray();
    }

    private static String base64Encode(byte[] bytes) {
        return Base64.encodeToString(bytes, Base64.NO_WRAP);
    }

    private static byte[] base64Decode(String text) {
        return Base64.decode(text, Base64.DEFAULT);
    }

    private static void handleException(Exception e) {
        Log.e(TAG, "RSA 处理失败", e);
    }
}
