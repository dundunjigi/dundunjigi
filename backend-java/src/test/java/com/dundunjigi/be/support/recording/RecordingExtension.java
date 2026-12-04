package com.dundunjigi.be.support.recording;

import com.dundunjigi.be.support.recording.Recordings.Mode;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * 테스트마다 녹화 세션을 연다. 파일은 테스트 클래스, 키는 테스트(매개변수 사례 포함)라서 하나만 돌려도, 순서를 바꿔 돌려도 같다.
 * {@code @BeforeAll} 의 호출은 클래스 세션({@code (class)})에 적힌다. 콜백은 사용자의 {@code @BeforeAll} · {@code @BeforeEach}
 * 보다 먼저, {@code @AfterEach} · {@code @AfterAll} 보다 나중에 돈다.
 */
public final class RecordingExtension
        implements BeforeAllCallback, AfterAllCallback, BeforeEachCallback, AfterEachCallback {

    private static final ExtensionContext.Namespace NAMESPACE =
            ExtensionContext.Namespace.create(RecordingExtension.class);
    private static final String[] TEST_SEGMENTS = {"[method:", "[test-template:", "[test-factory:"};

    @Override
    public void beforeAll(ExtensionContext context) {
        context.getStore(NAMESPACE).put(classSlot(context), Recordings.openClass(file(context)));
    }

    @Override
    public void afterAll(ExtensionContext context) {
        Recording session = context.getStore(NAMESPACE).remove(classSlot(context), Recording.class);
        if (session != null) {
            // PYTHON 의 클래스 세션은 Python 의 답 자체라 테스트 결과와 무관하게 남긴다
            Recordings.closeClass(session,
                    Recordings.mode() == Mode.PYTHON || context.getExecutionException().isEmpty());
        }
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        context.getStore(NAMESPACE).put(testSlot(context), Recordings.openTest(file(context), key(context)));
    }

    @Override
    public void afterEach(ExtensionContext context) {
        Recording session = context.getStore(NAMESPACE).remove(testSlot(context), Recording.class);
        if (session != null) {
            Recordings.closeTest(session, context.getExecutionException().isEmpty());
        }
    }

    // 자식 컨텍스트의 store 는 부모 것도 보여 주므로 칸 이름에 컨텍스트를 넣는다
    private static String classSlot(ExtensionContext context) {
        return "class " + context.getUniqueId();
    }

    private static String testSlot(ExtensionContext context) {
        return "test " + context.getUniqueId();
    }

    private static String file(ExtensionContext context) {
        return context.getRequiredTestClass().getName().replaceFirst("^com\\.dundunjigi\\.be\\.", "");
    }

    private static String key(ExtensionContext context) {
        String id = context.getUniqueId();
        for (String segment : TEST_SEGMENTS) {
            int start = id.indexOf(segment);
            if (start >= 0) {
                return id.substring(start);
            }
        }
        throw new IllegalStateException("테스트 키를 만들 수 없다: " + id);
    }
}
