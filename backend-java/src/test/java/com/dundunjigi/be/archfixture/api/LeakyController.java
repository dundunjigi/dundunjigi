package com.dundunjigi.be.archfixture.api;

import com.dundunjigi.be.archfixture.repository.FooRepository;

/** 위반: 컨트롤러가 repository 를 직접 부른다. */
public class LeakyController {
    private final FooRepository repository = new FooRepository();

    public void handle() {
        repository.save();
    }
}
