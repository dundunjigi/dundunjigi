package com.dundunjigi.be.support.recording;

import com.dundunjigi.be.support.recording.Recordings.Mode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 녹화 키 하나의 세션. 파일 {@code <root>/<file>.json} 은 {@code {"<key>": {"at", "calls": [{"label", "input", "output"}]}}} 모양이다.
 *
 * <p>입력은 매번 달라지는 부분을 지우고 저장 · 비교한다: UUID 는 {@code <uuid>}, 소수 자리와 오프셋이 있고 세션 시계와
 * {@link #NOW_WINDOW} 안인 ISO 시각은 {@code <now>}. 그 밖의 시각(소수 자리가 없는 것 포함)은 그대로 비교한다.
 *
 * <p>REPLAY 에서 자기 항목이 없는 세션은 둘러싼 클래스 세션의 시계를 잇는다. 그래서 테스트가 적히면 둘러싼 클래스 세션은 호출이
 * 없어도 {@code at} 만 든 항목을 남긴다({@code @BeforeAll} 이 심는 날짜가 녹화한 날이 되도록).
 */
final class Recording {

    private static final Pattern UUID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern FRACTIONAL_TIME =
            Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{1,9}(?:Z|[+-]\\d{2}:\\d{2})");
    private static final Duration NOW_WINDOW = Duration.ofMinutes(5);

    private final Path path;
    private final String file;
    private final String key;
    private final Mode mode;
    private final Instant at;
    private final Duration offset;
    /** 파일에 있던 호출. 녹화가 없으면 null. REPLAY 와 UPDATE 의 pythonOnly 가 읽는다. */
    private final ArrayNode recorded;
    /** 이 세션을 둘러싼 클래스 세션. 없으면 null. */
    private final Recording enclosing;
    /** 안쪽 세션이 적었다. 호출이 없어도 {@code at} 을 남긴다. */
    private boolean entryRequired;
    /** PYTHON · UPDATE 에서 새로 적을 호출. */
    private final List<JsonNode> calls = new ArrayList<>();
    private int next;
    private boolean answered;

    private Recording(Path path, String file, String key, Mode mode, Instant at, Duration offset, ArrayNode recorded,
            Recording enclosing) {
        this.path = path;
        this.file = file;
        this.key = key;
        this.mode = mode;
        this.at = at;
        this.offset = offset;
        this.recorded = recorded;
        this.enclosing = enclosing;
    }

    static Recording open(Path root, String file, String key, Mode mode) {
        return open(root, file, key, mode, null);
    }

    static Recording open(Path root, String file, String key, Mode mode, Recording enclosing) {
        Path resources = root.toAbsolutePath().getParent();
        if (mode != Mode.REPLAY && !Files.isDirectory(resources)) {
            throw new IllegalStateException("녹화를 적을 곳이 없다. 작업 폴더가 backend-java 인지 확인한다: " + resources);
        }
        Path path = root.resolve(file + ".json");
        JsonNode entry = mode == Mode.PYTHON ? null : load(path).get(key);
        ArrayNode recorded = entry == null ? null : (ArrayNode) entry.get("calls");
        Instant now = Instant.now();
        if (mode == Mode.REPLAY && entry != null) {
            Instant at = Instant.parse(entry.get("at").asString());
            return new Recording(path, file, key, mode, at, Duration.between(now, at), recorded, enclosing);
        }
        if (mode == Mode.REPLAY && enclosing != null) {
            return new Recording(path, file, key, mode, enclosing.at, enclosing.offset, recorded, enclosing);
        }
        return new Recording(path, file, key, mode, now, Duration.ZERO, recorded, enclosing);
    }

    String name() {
        return file + " " + key;
    }

    /** 세션이 시작하는 시점. REPLAY 면 녹화한 시각이다. */
    Instant at() {
        return at;
    }

    /** 세션 시계의 지금. REPLAY 면 녹화한 시각에서 흐른다. */
    Instant now() {
        return Instant.now().plus(offset);
    }

    synchronized JsonNode answer(String label, Object input, Supplier<?> python, Supplier<?> java) {
        JsonNode normalized = normalize(Recordings.tree(input));
        if (mode == Mode.REPLAY) {
            return replayNext(label, normalized);
        }
        JsonNode output = Recordings.tree(mode == Mode.PYTHON ? python.get() : java.get());
        ObjectNode call = Recordings.MAPPER.createObjectNode();
        call.put("label", label);
        call.set("input", normalized);
        call.set("output", output);
        calls.add(call);
        answered = true;
        return output.deepCopy();
    }

    /** Python 만 답할 수 있는 값. PYTHON 이 아니면 읽기만 한다. */
    synchronized JsonNode pythonOnly(String label, Object input, Supplier<?> python) {
        if (mode == Mode.PYTHON) {
            return answer(label, input, python, python);
        }
        JsonNode normalized = normalize(Recordings.tree(input));
        if (mode == Mode.REPLAY) {
            return replayNext(label, normalized);
        }
        // UPDATE: Java 호출이 늘거나 줄 수 있으므로 앞에서 읽은 곳 뒤의 같은 호출을 찾는다
        requireRecording(label);
        for (int i = next; i < recorded.size(); i++) {
            JsonNode call = recorded.get(i);
            if (matches(call, label, normalized)) {
                next = i + 1;
                calls.add(call);
                return call.get("output").deepCopy();
            }
        }
        throw new AssertionError("녹화에 이 호출이 없다: " + name() + "\n  지금: " + label + " " + normalized);
    }

    synchronized void close(boolean passed) {
        if (!passed) {
            return;
        }
        if (mode == Mode.REPLAY) {
            if (recorded != null && next < recorded.size()) {
                throw new AssertionError("녹화한 호출을 다 쓰지 않았다: " + name() + " (" + next + "/" + recorded.size()
                        + ")\n  다음 녹화: " + recorded.get(next).get("label").asString() + " "
                        + recorded.get(next).get("input"));
            }
            return;
        }
        if (answered || (calls.isEmpty() && entryRequired)) {
            ObjectNode entry = Recordings.MAPPER.createObjectNode();
            entry.put("at", at.toString());
            entry.putArray("calls").addAll(calls);
            save(entry);
            if (enclosing != null) {
                enclosing.requireEntry();
            }
        } else if (calls.isEmpty() && !holdsOnlyTheInstant()) {
            save(null);
        }
        // 읽기만 한 세션은 파일을 건드리지 않는다
    }

    private synchronized void requireEntry() {
        entryRequired = true;
        if (enclosing != null) {
            enclosing.requireEntry();
        }
    }

    /** 파일의 이 키가 호출 없이 {@code at} 만 든 항목인가. 안쪽 세션을 위한 것이라 남은 녹화가 아니다. */
    private boolean holdsOnlyTheInstant() {
        JsonNode entry = load(path).get(key);
        return entry != null && entry.get("calls").isEmpty();
    }

    private JsonNode replayNext(String label, JsonNode input) {
        requireRecording(label);
        if (next >= recorded.size()) {
            throw new AssertionError("녹화보다 호출이 많다: " + name() + "\n  지금: " + label + " " + input);
        }
        JsonNode call = recorded.get(next);
        if (!matches(call, label, input)) {
            throw new AssertionError("녹화한 호출과 다르다: " + name() + " #" + next
                    + "\n  녹화: " + call.get("label").asString() + " " + call.get("input")
                    + "\n  지금: " + label + " " + input);
        }
        next++;
        return call.get("output").deepCopy();
    }

    private void requireRecording(String label) {
        if (recorded == null) {
            throw new AssertionError("녹화가 없다: " + name() + " (" + label + ")");
        }
    }

    private static boolean matches(JsonNode call, String label, JsonNode input) {
        return call.get("label").asString().equals(label) && call.get("input").equals(input);
    }

    private JsonNode normalize(JsonNode node) {
        if (node.isString()) {
            return Recordings.MAPPER.getNodeFactory().stringNode(normalize(node.asString()));
        }
        if (node instanceof ArrayNode array) {
            ArrayNode out = Recordings.MAPPER.createArrayNode();
            array.forEach(child -> out.add(normalize(child)));
            return out;
        }
        if (node instanceof ObjectNode object) {
            ObjectNode out = Recordings.MAPPER.createObjectNode();
            for (Map.Entry<String, JsonNode> property : object.properties()) {
                String name = normalize(property.getKey());
                if (out.has(name)) {
                    throw new IllegalStateException("입력의 키가 정규화하면 겹친다: " + name);
                }
                out.set(name, normalize(property.getValue()));
            }
            return out;
        }
        return node;
    }

    private String normalize(String text) {
        Instant now = now();
        String withoutIds = UUID.matcher(text).replaceAll("<uuid>");
        return FRACTIONAL_TIME.matcher(withoutIds).replaceAll(m -> isNear(m.group(), now) ? "<now>" : m.group());
    }

    private static boolean isNear(String time, Instant now) {
        try {
            return Duration.between(OffsetDateTime.parse(time).toInstant(), now).abs().compareTo(NOW_WINDOW) <= 0;
        } catch (DateTimeException e) {
            return false; // 모양만 시각인 문자열
        }
    }

    private static ObjectNode load(Path path) {
        if (!Files.exists(path)) {
            return Recordings.MAPPER.createObjectNode();
        }
        try {
            return (ObjectNode) Recordings.MAPPER.readTree(Files.readString(path, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 이 키만 바꿔 쓴다. {@code entry} 가 null 이면 지운다. */
    private void save(ObjectNode entry) {
        ObjectNode before = load(path);
        if (entry == null && !before.has(key)) {
            return;
        }
        Map<String, JsonNode> sorted = new TreeMap<>();
        before.properties().forEach(p -> sorted.put(p.getKey(), p.getValue()));
        if (entry == null) {
            sorted.remove(key);
        } else {
            sorted.put(key, entry);
        }
        try {
            if (sorted.isEmpty()) {
                Files.delete(path);
                return;
            }
            ObjectNode out = Recordings.MAPPER.createObjectNode();
            sorted.forEach(out::set);
            DefaultIndenter indenter = new DefaultIndenter("  ", "\n");
            String text = Recordings.MAPPER.writer()
                    .with(new DefaultPrettyPrinter().withObjectIndenter(indenter).withArrayIndenter(indenter))
                    .writeValueAsString(out);
            Files.createDirectories(path.getParent());
            // 쓰다가 끊겨도 기존 녹화가 깨지지 않게 같은 폴더의 임시 파일을 옮긴다
            Path temporary = Files.createTempFile(path.getParent(), file, ".tmp");
            try {
                Files.writeString(temporary, escapeLoneSurrogates(text) + "\n", StandardCharsets.UTF_8);
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 짝 없는 서로게이트는 UTF-8 로 쓸 수 없다. JSON 에서는 문자열 안에만 나오므로 {@code \}{@code uXXXX} 로 바꾼다. */
    private static String escapeLoneSurrogates(String text) {
        StringBuilder out = new StringBuilder(text.length());
        text.codePoints().forEach(c -> {
            if (c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE) {
                out.append(String.format("\\u%04x", c));
            } else {
                out.appendCodePoint(c);
            }
        });
        return out.toString();
    }
}
