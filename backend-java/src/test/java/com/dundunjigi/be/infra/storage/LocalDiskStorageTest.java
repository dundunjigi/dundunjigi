package com.dundunjigi.be.infra.storage;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 기대값은 Python {@code LocalDiskStorage(base_url=…).url(key)} 를 실행해 얻었다. */
class LocalDiskStorageTest {
    private static LocalDiskStorage storage(String base) {
        return new LocalDiskStorage(new StorageProperties("local", base));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "http://api:8000/media|meals/u/a.jpg|http://api:8000/media/meals/u/a.jpg",
            "http://api:8000/media/|meals/u/a.jpg|http://api:8000/media/meals/u/a.jpg",
            "http://api:8000/media//|meals/u/a.jpg|http://api:8000/media/meals/u/a.jpg",
            "http://api:8000/media|meals/u/한 글.jpg|http://api:8000/media/meals/u/한 글.jpg",
            "http://api:8000/media/|/x.jpg|http://api:8000/media//x.jpg",
    })
    void buildsTheSameUrlAsPython(String base, String key, String expected) {
        assertThat(storage(base).url(key)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"http://api:8000/media||http://api:8000/media/"})
    void emptyKeyKeepsTheTrailingSlash(String base, String key, String expected) {
        assertThat(storage(base).url(key == null ? "" : key)).isEqualTo(expected);
    }
}
