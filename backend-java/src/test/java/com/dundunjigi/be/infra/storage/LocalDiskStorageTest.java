package com.dundunjigi.be.infra.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 기대값은 Python {@code LocalDiskStorage(base_url=…).url(key)} 를 실행해 얻었다. */
class LocalDiskStorageTest {
    private static LocalDiskStorage storage(String base) {
        return new LocalDiskStorage(StorageTestProps.local(base, "build/tmp/local-disk-test"));
    }

    @Test
    void saveCreatesParentsAndOverwrites(@TempDir Path tmp) throws Exception {
        LocalDiskStorage s = new LocalDiskStorage(StorageTestProps.local("http://x/media", tmp.toString()));
        s.save("meals/x.png", new byte[] {1, 2});
        assertThat(Files.readAllBytes(tmp.resolve("meals/x.png"))).containsExactly(1, 2);
        s.save("meals/x.png", new byte[] {9});
        assertThat(Files.readAllBytes(tmp.resolve("meals/x.png"))).containsExactly(9);
    }

    @Test
    void clientUrlIsRelativeMediaPath() {
        assertThat(storage("http://api:8000/media").clientUrl("meals/x.png")).isEqualTo("/media/meals/x.png");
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
