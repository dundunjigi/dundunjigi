package com.dundunjigi.be.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 실제 Alembic 스키마 위에서 앱 전체를 띄운다. 하위 클래스는 MockMvc 를 주입받아 쓴다. */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class IntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AlembicPostgres.register(registry);
    }
}
