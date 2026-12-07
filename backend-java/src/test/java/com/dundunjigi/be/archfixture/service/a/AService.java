package com.dundunjigi.be.archfixture.service.a;

import com.dundunjigi.be.archfixture.service.b.BService;

/** 위반: 서비스가 다른 서비스를 직접 부른다. */
public class AService {
    private final BService b = new BService();

    public void work() {
        b.work();
    }
}
