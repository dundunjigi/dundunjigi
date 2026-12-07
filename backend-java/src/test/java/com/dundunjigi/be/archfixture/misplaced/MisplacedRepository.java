package com.dundunjigi.be.archfixture.misplaced;

import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.Repository;

/** 앱 컴포넌트 스캔이 test 클래스도 훑으므로, 리포지터리 빈으로 만들어지지 않게 막는다. */
@NoRepositoryBean
public interface MisplacedRepository extends Repository<Object, Long> {}
