package com.dundunjigi.be.core.codec;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;

/**
 * Python {@code base64.urlsafe_b64encode} · {@code urlsafe_b64decode} ({@code PythonBase64ParityTest} 가 테스트 이미지의
 * Python 3.12 와 대조한다).
 *
 * <p>디코드는 {@code backend/app/services/meal.py::decode_cursor} 처럼 {@code str.encode()}(UTF-8) 한 바이트를 받는다.
 * {@code Lib/base64.py::urlsafe_b64decode} 가 {@code -}→{@code +} · {@code _}→{@code /} 로 바꾼 뒤 부르는
 * CPython 3.12 {@code Modules/binascii.c::binascii_a2b_base64_impl} 의 <b>비엄격</b>({@code strict_mode=False}) 경로를 옮겼다:
 * <ul>
 *   <li>알파벳 밖 바이트(비 ASCII 포함)는 버린다.
 *   <li>{@code =} 는 쿼드 안 위치가 2 이상이고 (위치 + 연속 패딩 수) 가 4 에 닿으면 거기서 디코드를 끝낸다 — 뒤는 버린다.
 *       그 밖의 {@code =} 는 무시한다. 패딩이 아닌 글자가 오면 연속 패딩 수를 0 으로 되돌린다.
 *   <li>끝났을 때 쿼드 위치가 1 이면 "Invalid base64-encoded string", 2 · 3 이면 "Incorrect padding" — 둘 다 empty.
 * </ul>
 */
public final class PythonBase64 {

    private static final Base64.Encoder URLSAFE = Base64.getUrlEncoder();
    private static final byte[] TABLE = new byte[256];

    static {
        Arrays.fill(TABLE, (byte) -1);
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        for (int i = 0; i < alphabet.length(); i++) {
            TABLE[alphabet.charAt(i)] = (byte) i;
        }
    }

    private PythonBase64() {}

    /** {@code base64.urlsafe_b64encode(data).decode()} — 패딩을 붙인다. */
    public static String urlsafeEncode(byte[] data) {
        return URLSAFE.encodeToString(data);
    }

    /**
     * {@code base64.urlsafe_b64decode(s.encode())} — {@code binascii.Error} 거나 {@code s} 를 UTF-8 로 못 바꾸면(고아 서로게이트,
     * Python 에선 UnicodeEncodeError) empty.
     */
    public static Optional<byte[]> urlsafeDecode(String s) {
        byte[] ascii;
        try {
            ByteBuffer buf = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(s));
            ascii = new byte[buf.remaining()];
            buf.get(ascii);
        } catch (CharacterCodingException e) {
            return Optional.empty();
        }
        return a2bBase64(ascii);
    }

    /** {@code binascii_a2b_base64_impl(data, strict_mode=0)} — urlsafe 치환({@code -_} → {@code +/})을 함께 한다. */
    private static Optional<byte[]> a2bBase64(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length / 4 * 3 + 3);
        int quadPos = 0;
        int leftchar = 0;
        int pads = 0;
        for (byte raw : data) {
            int ch = raw & 0xff;
            if (ch == '-') {
                ch = '+';
            } else if (ch == '_') {
                ch = '/';
            }
            if (ch == '=') {
                if (quadPos >= 2 && quadPos + ++pads >= 4) {
                    return Optional.of(out.toByteArray()); // goto done
                }
                continue;
            }
            int v = TABLE[ch];
            if (v < 0) {
                continue;
            }
            pads = 0;
            switch (quadPos) {
                case 0 -> {
                    quadPos = 1;
                    leftchar = v;
                }
                case 1 -> {
                    quadPos = 2;
                    out.write((leftchar << 2) | (v >> 4));
                    leftchar = v & 0x0f;
                }
                case 2 -> {
                    quadPos = 3;
                    out.write((leftchar << 4) | (v >> 2));
                    leftchar = v & 0x03;
                }
                default -> {
                    quadPos = 0;
                    out.write((leftchar << 6) | v);
                    leftchar = 0;
                }
            }
        }
        return quadPos != 0 ? Optional.empty() : Optional.of(out.toByteArray());
    }
}
