package com.dundunjigi.be.archfixture.api;

import org.springframework.transaction.support.TransactionTemplate;

/** 위반: 큐 밖에서 트랜잭션을 코드로 연다. */
public class TxTemplateController {
    private TransactionTemplate template;

    public void handle() {
        template.executeWithoutResult(s -> {});
    }
}
