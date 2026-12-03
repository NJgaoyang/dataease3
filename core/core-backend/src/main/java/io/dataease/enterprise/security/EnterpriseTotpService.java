package io.dataease.enterprise.security;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import io.dataease.api.permissions.login.vo.MfaQrVO;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;

@Component
public class EnterpriseTotpService {
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final SecureRandom RANDOM = new SecureRandom();

    public String newSecret() {
        byte[] bytes = new byte[20]; RANDOM.nextBytes(bytes); return encode(bytes);
    }

    public boolean verify(String secret, String code) {
        if (secret == null || code == null || !code.matches("\\d{6}")) return false;
        byte[] key;
        try { key = decode(secret); } catch (RuntimeException e) { return false; }
        long counter = System.currentTimeMillis() / 1000L / 30L;
        for (long offset=-1; offset<=1; offset++) {
            String expected = hotp(key, counter + offset);
            if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), code.getBytes(StandardCharsets.US_ASCII))) return true;
        }
        return false;
    }

    public MfaQrVO qr(String account, String secret) {
        try {
            String uri = "otpauth://totp/" + enc("DataEase:" + account) + "?secret=" + secret
                    + "&issuer=" + enc("DataEase") + "&algorithm=SHA1&digits=6&period=30";
            Map<EncodeHintType,Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.MARGIN, 1);
            BitMatrix matrix = new QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, 320, 320, hints);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(MatrixToImageWriter.toBufferedImage(matrix), "PNG", out);
            MfaQrVO result = new MfaQrVO();
            result.setImg("data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray()));
            return result;
        } catch (Exception e) { throw new IllegalStateException("Unable to generate MFA QR code", e); }
    }

    private String hotp(byte[] key, long counter) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1"); mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(counter).array());
            int offset = hash[hash.length - 1] & 15;
            int binary = ((hash[offset] & 127) << 24) | ((hash[offset+1] & 255) << 16)
                    | ((hash[offset+2] & 255) << 8) | (hash[offset+3] & 255);
            return String.format(Locale.ROOT, "%06d", binary % 1_000_000);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    private String encode(byte[] input) {
        StringBuilder out = new StringBuilder(); int buffer=0,bits=0;
        for(byte b:input){buffer=(buffer<<8)|(b&255);bits+=8;while(bits>=5){out.append(BASE32.charAt((buffer>>(bits-5))&31));bits-=5;}}
        if(bits>0) out.append(BASE32.charAt((buffer<<(5-bits))&31)); return out.toString();
    }
    private byte[] decode(String value) {
        ByteArrayOutputStream out=new ByteArrayOutputStream();int buffer=0,bits=0;
        for(char c:value.replace("=","").replace(" ","").toUpperCase(Locale.ROOT).toCharArray()){int i=BASE32.indexOf(c);if(i<0)throw new IllegalArgumentException();buffer=(buffer<<5)|i;bits+=5;if(bits>=8){out.write((buffer>>(bits-8))&255);bits-=8;}}
        return out.toByteArray();
    }
    private String enc(String v){return URLEncoder.encode(v,StandardCharsets.UTF_8).replace("+","%20");}
}
