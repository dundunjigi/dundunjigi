package com.dundunjigi.be.infra.storage;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Python {@code Path(key).suffix.lower()} 규칙. */
class ContentTypesTest {
    @ParameterizedTest
    @CsvSource({
        "meals/a.JPG,image/jpeg", "a.jpeg,image/jpeg", "a.png,image/png", "a.webp,image/webp",
        "a.HEIC,image/heic", "a.heif,image/heif", "a.gif,image/gif",
        "meals/a.bin,application/octet-stream", "meals/noext,application/octet-stream",
        "a.dir/noext,application/octet-stream", ".jpg,application/octet-stream",
        "a.jpg.,application/octet-stream", "a.tar.png,image/png"
    })
    void of(String key, String expected) {
        assertThat(ContentTypes.of(key)).isEqualTo(expected);
    }
}
