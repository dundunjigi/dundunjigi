# JMeter 5.6.3 + Prometheus 리스너 + Concurrency Thread Group. 출처는 공식 배포 · Maven Central · 플러그인 GitHub 릴리스뿐.
FROM eclipse-temurin:21-jre

ARG JMETER_VERSION=5.6.3
ARG JMETER_SHA512=5978a1a35edb5a7d428e270564ff49d2b1b257a65e17a759d259a9283fc17093e522fe46f474a043864aea6910683486340706d745fcdf3db1505fd71e689083
ARG PROM_PLUGIN_VERSION=0.7.1
ARG PLUGINS_MANAGER_VERSION=2.0
ARG CMDRUNNER_VERSION=2.3
# 두 Maven Central jar 는 게시된 .sha1 과도 대조해 정했다. GitHub 릴리스 jar 는 게시된 체크섬이 없어 우리가 받아 계산한 값으로 고정한다.
ARG PLUGINS_MANAGER_SHA256=bc5a9916da44b19f26dada0a09fd7df17f60026dc5d71d30e6f983ef515fa99d
ARG CMDRUNNER_SHA256=f7674154e38428e6bab0261c7dc8af1b9c59f241df4d58a077462432b8fac64e
ARG PROM_PLUGIN_SHA256=597f38755cd0b3d5c1837c30fd377144387ddea56bd4d16deb1d3bc05b11d370

RUN apt-get update \
 && apt-get install -y --no-install-recommends curl ca-certificates \
 && rm -rf /var/lib/apt/lists/*

ENV JMETER_HOME=/opt/jmeter
RUN curl -fsSL -o /tmp/jmeter.tgz https://archive.apache.org/dist/jmeter/binaries/apache-jmeter-${JMETER_VERSION}.tgz \
 && echo "${JMETER_SHA512}  /tmp/jmeter.tgz" | sha512sum -c - \
 && mkdir -p ${JMETER_HOME} && tar -xzf /tmp/jmeter.tgz -C ${JMETER_HOME} --strip-components=1 \
 && rm /tmp/jmeter.tgz

# Concurrency Thread Group (jpgc-casutg) — 플러그인 매니저 CLI 로 버전을 고정해 설치 (GUI 에서 설치한 3.1.1 과 맞춘다)
RUN curl -fsSL -o ${JMETER_HOME}/lib/ext/jmeter-plugins-manager.jar \
      https://repo1.maven.org/maven2/kg/apc/jmeter-plugins-manager/${PLUGINS_MANAGER_VERSION}/jmeter-plugins-manager-${PLUGINS_MANAGER_VERSION}.jar \
 && echo "${PLUGINS_MANAGER_SHA256}  ${JMETER_HOME}/lib/ext/jmeter-plugins-manager.jar" | sha256sum -c - \
 && curl -fsSL -o ${JMETER_HOME}/lib/cmdrunner-${CMDRUNNER_VERSION}.jar \
      https://repo1.maven.org/maven2/kg/apc/cmdrunner/${CMDRUNNER_VERSION}/cmdrunner-${CMDRUNNER_VERSION}.jar \
 && echo "${CMDRUNNER_SHA256}  ${JMETER_HOME}/lib/cmdrunner-${CMDRUNNER_VERSION}.jar" | sha256sum -c - \
 && java -cp ${JMETER_HOME}/lib/ext/jmeter-plugins-manager.jar org.jmeterplugins.repository.PluginManagerCMDInstaller \
 && ${JMETER_HOME}/bin/PluginsManagerCMD.sh install jpgc-casutg=3.1.1

RUN curl -fsSL -o ${JMETER_HOME}/lib/ext/jmeter-prometheus-plugin.jar \
      https://github.com/johrstrom/jmeter-prometheus-plugin/releases/download/${PROM_PLUGIN_VERSION}/jmeter-prometheus-plugin-${PROM_PLUGIN_VERSION}.jar \
 && echo "${PROM_PLUGIN_SHA256}  ${JMETER_HOME}/lib/ext/jmeter-prometheus-plugin.jar" | sha256sum -c -

ENV PATH="${JMETER_HOME}/bin:${PATH}"
WORKDIR /perf
COPY run.sh /usr/local/bin/run.sh
RUN chmod +x /usr/local/bin/run.sh
EXPOSE 9270
ENTRYPOINT ["/usr/local/bin/run.sh"]
