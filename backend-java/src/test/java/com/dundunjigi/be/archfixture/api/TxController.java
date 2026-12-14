package com.dundunjigi.be.archfixture.api;

import org.springframework.transaction.annotation.Transactional;

/** 위반: 트랜잭션 경계를 service 밖에서 정한다. */
public class TxController {
    @Transactional
    public void handle() {}
}
