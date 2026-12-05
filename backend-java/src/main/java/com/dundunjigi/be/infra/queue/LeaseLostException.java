package com.dundunjigi.be.infra.queue;

/**
 * lease 를 잃었다 — 만료돼 다른 워커가 회수했다. (Python {@code LeaseLostError})
 *
 * <p>이 워커가 {@code complete} 안에서 쓴 도메인 변경은 롤백됐다. 실패로 기록하지 않는다 —
 * 그 작업은 이제 다른 워커 몫이고, 기록하면 남의 시도를 깎는다.
 */
public class LeaseLostException extends RuntimeException {
    public LeaseLostException(String message) {
        super(message);
    }
}
