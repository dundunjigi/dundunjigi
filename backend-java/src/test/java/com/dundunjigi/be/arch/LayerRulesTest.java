package com.dundunjigi.be.arch;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class LayerRulesTest {

    private static final String PROD = "com.dundunjigi.be";
    private static final String FIXTURE = "com.dundunjigi.be.archfixture";

    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(PROD);

    private static final JavaClasses VIOLATIONS = new ClassFileImporter().importPackages(FIXTURE);

    // ── 규칙이 위반을 실제로 잡는가 ──────────────────────────────

    @Test
    void catches_service_to_service_dependency() {
        assertThatThrownBy(() -> LayerRules.servicesDoNotDependOnEachOther(FIXTURE).check(VIOLATIONS))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("AService");
    }

    @Test
    void catches_repository_used_outside_service() {
        assertThatThrownBy(() -> LayerRules.repositoriesOnlyUsedByServices(FIXTURE).check(VIOLATIONS))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("LeakyController");
    }

    @Test
    void catches_transactional_outside_service() {
        assertThatThrownBy(() -> LayerRules.transactionalOnlyInServices(FIXTURE).check(VIOLATIONS))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("TxController");
    }

    @Test
    void catches_repository_outside_repository_package() {
        assertThatThrownBy(() -> LayerRules.repositoriesLiveInRepositoryPackage(FIXTURE).check(VIOLATIONS))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("MisplacedRepository");
    }

    @Test
    void catches_class_directly_in_service_package() {
        assertThatThrownBy(() -> LayerRules.noClassesDirectlyInService(FIXTURE).check(VIOLATIONS))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("LooseService");
    }

    @Test
    void catches_jakarta_transactional_outside_service() {
        assertThatThrownBy(() -> LayerRules.transactionalOnlyInServices(FIXTURE).check(VIOLATIONS))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("JakartaTxController");
    }

    @Test
    void catches_transaction_template_outside_queue() {
        assertThatThrownBy(() -> LayerRules.programmaticTransactionsOnlyInQueue(FIXTURE).check(VIOLATIONS))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("TxTemplateController");
    }

    @Test
    void catches_jdbc_outside_repository_and_queue() {
        assertThatThrownBy(() -> LayerRules.jdbcOnlyInRepositoriesAndQueue(FIXTURE).check(VIOLATIONS))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("JdbcController");
    }

    // ── 운영 코드는 지킨다 ───────────────────────────────────────

    @Test
    void production_repositories_live_in_repository_package() {
        LayerRules.repositoriesLiveInRepositoryPackage(PROD).check(PRODUCTION);
    }

    @Test
    void production_has_no_class_directly_in_service() {
        LayerRules.noClassesDirectlyInService(PROD).check(PRODUCTION);
    }

    @Test
    void production_services_do_not_depend_on_each_other() {
        LayerRules.servicesDoNotDependOnEachOther(PROD).check(PRODUCTION);
    }

    @Test
    void production_repositories_are_only_used_by_services() {
        LayerRules.repositoriesOnlyUsedByServices(PROD).check(PRODUCTION);
    }

    @Test
    void production_transactions_are_only_in_services() {
        LayerRules.transactionalOnlyInServices(PROD).check(PRODUCTION);
    }

    @Test
    void production_programmatic_transactions_are_only_in_queue() {
        LayerRules.programmaticTransactionsOnlyInQueue(PROD).check(PRODUCTION);
    }

    @Test
    void production_jdbc_is_only_in_repositories_and_queue() {
        LayerRules.jdbcOnlyInRepositoriesAndQueue(PROD).check(PRODUCTION);
    }
}
