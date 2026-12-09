# JMeter 5.6.3 + Prometheus 리스너 + Concurrency Thread Group. 출처는 공식 배포 · Maven Central · 플러그인 GitHub 릴리스뿐.
FROM eclipse-temurin:21-jre

ARG JMETER_VERSION=5.6.3
ARG JMETER_SHA512=5978a1a35edb5a7d428e270564ff49d2b1b257a65e17a759d259a9283fc17093e522fe46f474a043864aea6910683486340706d745fcdf3db1505fd71e689083
ARG PROM_PLUGIN_VERSION=0.7.1
ARG PLUGINS_MANAGER_VERSION=2.0
ARG CMDRUNNER_VERSION=2.3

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
 && curl -fsSL -o ${JMETER_HOME}/lib/cmdrunner-${CMDRUNNER_VERSION}.jar \
      https://repo1.maven.org/maven2/kg/apc/cmdrunner/${CMDRUNNER_VERSION}/cmdrunner-${CMDRUNNER_VERSION}.jar \
 && java -cp ${JMETER_HOME}/lib/ext/jmeter-plugins-manager.jar org.jmeterplugins.repository.PluginManagerCMDInstaller \
 && ${JMETER_HOME}/bin/PluginsManagerCMD.sh install jpgc-casutg=3.1.1

RUN curl -fsSL -o ${JMETER_HOME}/lib/ext/jmeter-prometheus-plugin.jar \
      https://github.com/johrstrom/jmeter-prometheus-plugin/releases/download/${PROM_PLUGIN_VERSION}/jmeter-prometheus-plugin-${PROM_PLUGIN_VERSION}.jar

ENV PATH="${JMETER_HOME}/bin:${PATH}"
WORKDIR /perf
COPY run.sh /usr/local/bin/run.sh
RUN chmod +x /usr/local/bin/run.sh
EXPOSE 9270
ENTRYPOINT ["/usr/local/bin/run.sh"]
