package z.runtime;

import z.lang.ZType;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 编解码与正则表达式服务：Base64 / Hex / URL / 字符集 / java.util.regex 句柄。
 *
 * <p>通过 {@link NativeRegistry} 的 codec.* 与 regex.* 白名单暴露给 Z 源码；
 * Pattern / Matcher 句柄由宿主持有，Z 层只看到 long 句柄。</p>
 */
public final class CodecService {
    private static final class MatcherState {
        final Matcher matcher;
        MatcherState(Matcher matcher) { this.matcher = matcher; }
    }

    private final Map<Long, Pattern> patterns = new ConcurrentHashMap<>();
    private final Map<Long, MatcherState> matchers = new ConcurrentHashMap<>();
    private final AtomicLong nextId = new AtomicLong(1);

    public String base64Encode(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    public String base64EncodeBytes(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    public byte[] base64Decode(String text) {
        return Base64.getDecoder().decode(text);
    }

    public String hexEncode(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            int v = b & 0xff;
            sb.append(Character.forDigit(v >>> 4, 16));
            sb.append(Character.forDigit(v & 0x0f, 16));
        }
        return sb.toString();
    }

    public byte[] hexDecode(String hex) {
        if ((hex.length() & 1) != 0) throw new IllegalArgumentException("Hex 长度必须为偶数");
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("非法 Hex 字符: " + hex);
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    public String urlEncode(String text) {
        try {
            return URLEncoder.encode(text, StandardCharsets.UTF_8.name());
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    public String urlDecode(String text) {
        try {
            return URLDecoder.decode(text, StandardCharsets.UTF_8.name());
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    public byte[] encode(String text, String charset) {
        return text.getBytes(Charset.forName(charset));
    }

    public String decode(byte[] data, String charset) {
        return new String(data, Charset.forName(charset));
    }

    /** 将字节数组打包为单条目 ZIP（条目名 data）。 */
    public byte[] zip(byte[] data) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream out = new ZipOutputStream(bytes)) {
                out.putNextEntry(new ZipEntry("data"));
                out.write(data);
                out.closeEntry();
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("ZIP 压缩失败", e);
        }
    }

    /** 解压单条目 ZIP；损坏或非法数据抛 IllegalArgumentException。 */
    public byte[] unzip(byte[] data) {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry entry = in.getNextEntry();
            if (entry == null) throw new IllegalArgumentException("ZIP 中没有条目");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalArgumentException("ZIP 解压失败: " + e.getMessage(), e);
        }
    }

    public long compile(String regex) {
        long id = nextId.getAndIncrement();
        patterns.put(id, Pattern.compile(regex));
        return id;
    }

    public long matcher(long patternId, String input) {
        Pattern p = patterns.get(patternId);
        if (p == null) throw new IllegalStateException("无效的正则 Pattern 句柄: " + patternId);
        long id = nextId.getAndIncrement();
        matchers.put(id, new MatcherState(p.matcher(input)));
        return id;
    }

    public boolean find(long matcherId) {
        return matcher(matcherId).find();
    }

    public boolean matches(long matcherId) {
        return matcher(matcherId).matches();
    }

    public boolean lookingAt(long matcherId) {
        return matcher(matcherId).lookingAt();
    }

    public String group(long matcherId, int index) {
        return matcher(matcherId).group(index);
    }

    public int groupCount(long matcherId) {
        return matcher(matcherId).groupCount();
    }

    public int start(long matcherId, int index) {
        return matcher(matcherId).start(index);
    }

    public int end(long matcherId, int index) {
        return matcher(matcherId).end(index);
    }

    public String replaceAll(long patternId, String input, String replacement) {
        return pattern(patternId).matcher(input).replaceAll(replacement);
    }

    public List<String> split(long patternId, String input) {
        return Arrays.asList(pattern(patternId).split(input, -1));
    }

    public boolean matches(String regex, String input) {
        return Pattern.matches(regex, input);
    }

    public String replaceAll(String regex, String input, String replacement) {
        return Pattern.compile(regex).matcher(input).replaceAll(replacement);
    }

    public List<String> split(String regex, String input) {
        return Arrays.asList(Pattern.compile(regex).split(input, -1));
    }

    public void close(long handle) {
        patterns.remove(handle);
        matchers.remove(handle);
    }

    public static ZArray toZBytes(byte[] data) {
        return FsService.toZBytes(data);
    }

    public static byte[] toJavaBytes(ZArray data) {
        return FsService.toJavaBytes(data);
    }

    private Pattern pattern(long id) {
        Pattern p = patterns.get(id);
        if (p == null) throw new IllegalStateException("无效的正则 Pattern 句柄: " + id);
        return p;
    }

    private Matcher matcher(long id) {
        MatcherState state = matchers.get(id);
        if (state == null) throw new IllegalStateException("无效的正则 Matcher 句柄: " + id);
        return state.matcher;
    }
}
