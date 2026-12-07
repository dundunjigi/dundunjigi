package com.dundunjigi.be.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;

/** backend/README.md 「절대 규칙」 5 를 강제한다. root 는 검사할 루트 패키지다. */
public final class LayerRules {

    private static final String SPRING_TX = "org.springframework.transaction.annotation.Transactional";
    private static final String JAKARTA_TX = "jakarta.transaction.Transactional";

    private LayerRules() {}

    /** service.user · service.medication … 는 서로 참조하지 않는다. 조합은 api · internal · worker 에서. */
    public static ArchRule servicesDoNotDependOnEachOther(String root) {
        return slices().matching(root + ".service.(*)..")
                .should().notDependOnEachOther()
                .allowEmptyShould(true);
    }

    /** DB 접근은 service 를 거친다. */
    public static ArchRule repositoriesOnlyUsedByServices(String root) {
        return classes().that().resideInAPackage(root + ".repository..")
                .should().onlyHaveDependentClassesThat()
                .resideInAnyPackage(root + ".repository..", root + ".service..")
                .allowEmptyShould(true);
    }

    /** Spring Data 리포지터리는 repository 패키지에만. 밖에 두면 repositoriesOnlyUsedByServices 를 빠져나간다. */
    public static ArchRule repositoriesLiveInRepositoryPackage(String root) {
        return classes().that().areAssignableTo(org.springframework.data.repository.Repository.class)
                .and().resideInAPackage(root + "..")
                .should().resideInAPackage(root + ".repository..")
                .allowEmptyShould(true);
    }

    /** service 바로 아래 클래스는 slice(service.(*)) 규칙을 빠져나간다. 서비스는 service.<모듈> 에. */
    public static ArchRule noClassesDirectlyInService(String root) {
        return noClasses().should().resideInAPackage(root + ".service")
                .allowEmptyShould(true);
    }

    /** 트랜잭션 경계(commit/rollback)는 service 가 정한다. */
    public static ArchRule transactionalOnlyInServices(String root) {
        String outside = root + ".service..";
        return CompositeArchRule.of(
                        noClasses().that().resideOutsideOfPackage(outside)
                                .and().resideInAPackage(root + "..")
                                .should().beAnnotatedWith(SPRING_TX)
                                .orShould().beAnnotatedWith(JAKARTA_TX)
                                .allowEmptyShould(true))
                .and(noMethods().that().areDeclaredInClassesThat().resideOutsideOfPackage(outside)
                        .and().areDeclaredInClassesThat().resideInAPackage(root + "..")
                        .should().beAnnotatedWith(SPRING_TX)
                        .orShould().beAnnotatedWith(JAKARTA_TX)
                        .allowEmptyShould(true));
    }

    /** 트랜잭션을 코드로 여닫는 건 큐뿐이다. 나머지는 service 의 @Transactional 로 경계를 정한다. */
    public static ArchRule programmaticTransactionsOnlyInQueue(String root) {
        return noClasses().that().resideInAPackage(root + "..")
                .and().resideOutsideOfPackage(root + ".infra.queue..")
                .should().dependOnClassesThat().haveFullyQualifiedName(
                        "org.springframework.transaction.support.TransactionTemplate")
                .allowEmptyShould(true);
    }

    /** SQL 직접 실행은 repository 와 큐에서만 (헬스체크 제외). */
    public static ArchRule jdbcOnlyInRepositoriesAndQueue(String root) {
        return noClasses().that().resideInAPackage(root + "..")
                .and().resideOutsideOfPackages(
                        root + ".repository..", root + ".infra.queue..", root + ".core.health..")
                .should().dependOnClassesThat().resideInAPackage("org.springframework.jdbc.core..")
                .allowEmptyShould(true);
    }
}
