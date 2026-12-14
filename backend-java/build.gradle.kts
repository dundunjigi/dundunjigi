plugins {
	java
	id("org.springframework.boot") version "4.2.0"
	id("io.spring.dependency-management") version "1.1.7"
}

group = "com.dundunjigi"
version = "0.0.1-SNAPSHOT"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(21)
	}
}

repositories {
	mavenCentral()
}

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-data-jpa")
	implementation("org.springframework.boot:spring-boot-starter-flyway")
	runtimeOnly("org.flywaydb:flyway-database-postgresql")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	runtimeOnly("io.micrometer:micrometer-registry-prometheus")
	implementation(platform("software.amazon.awssdk:bom:2.59.16"))
	implementation("software.amazon.awssdk:s3") {
		exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
		exclude(group = "software.amazon.awssdk", module = "apache-client")
	}
	implementation("software.amazon.awssdk:url-connection-client")
	runtimeOnly("org.postgresql:postgresql")
	testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
	testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	testImplementation("org.springframework.boot:spring-boot-testcontainers")
	testImplementation("org.testcontainers:testcontainers-junit-jupiter")
	testImplementation("org.testcontainers:testcontainers-postgresql")
	testImplementation("org.testcontainers:testcontainers-minio")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
	testImplementation("com.tngtech.archunit:archunit-junit5:1.4.1")
}

tasks.named<Jar>("jar") {
	enabled = false
}

tasks.withType<Test> {
	useJUnitPlatform()
	// RANDOM_PORT 테스트 컨텍스트가 여럿 떠도 management 포트(운영 8081)가 겹치지 않게 한다
	systemProperty("management.server.port", "0")
	// 녹화 재생(기본) · update. 지원 코드는 test/.../support/recording
	systemProperty("recordings", providers.gradleProperty("recordings").getOrElse("replay"))
	inputs.property("recordings", providers.gradleProperty("recordings").getOrElse("replay"))
	// BeRulesFileTest 가 읽는다 — 파일만 바꿔도 다시 돈다
	inputs.file("contract/be-rules.json").withPathSensitivity(PathSensitivity.RELATIVE)
}
