package com.dundunjigi.be.archfixture.api;

import org.springframework.jdbc.core.JdbcTemplate;

/** 위반: repository · 큐 밖에서 SQL 을 직접 실행한다. */
public class JdbcController {
    private JdbcTemplate jdbc;

    public void handle() {
        jdbc.update("SELECT 1");
    }
}
