FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /workspace

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY libs/sso-java-sdk/pom.xml libs/sso-java-sdk/pom.xml
COPY services/management-api/pom.xml services/management-api/pom.xml
COPY services/sso-worker/pom.xml services/sso-worker/pom.xml
COPY apps/demo-erp/pom.xml apps/demo-erp/pom.xml
COPY apps/demo-crm/pom.xml apps/demo-crm/pom.xml

RUN sed -i 's/\r$//' mvnw && chmod +x mvnw \
    && ./mvnw -B -pl apps/demo-crm -am dependency:go-offline

COPY libs/sso-java-sdk/src libs/sso-java-sdk/src
COPY apps/demo-crm/src apps/demo-crm/src
RUN ./mvnw -B -pl apps/demo-crm -am package -DskipTests \
    && cp apps/demo-crm/target/demo-crm-*.jar /workspace/app.jar

FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

RUN addgroup -S app && adduser -S -G app app

COPY --from=build --chown=app:app /workspace/app.jar /app/app.jar

RUN printf '%s\n' \
    '#!/bin/sh' \
    'set -eu' \
    'TRUSTSTORE_OPTS=""' \
    'if [ -f /certs/sso.crt ]; then' \
    '  TRUSTSTORE="/tmp/sso-cacerts"' \
    '  cp -L "${JAVA_HOME}/lib/security/cacerts" "$TRUSTSTORE"' \
    '  chmod 600 "$TRUSTSTORE"' \
    '  keytool -delete -alias sso-local-ca -keystore "$TRUSTSTORE" -storepass changeit >/dev/null 2>&1 || true' \
    '  keytool -importcert -noprompt -trustcacerts \' \
    '    -alias sso-local-ca \' \
    '    -file /certs/sso.crt \' \
    '    -keystore "$TRUSTSTORE" \' \
    '    -storepass changeit' \
    '  TRUSTSTORE_OPTS="-Djavax.net.ssl.trustStore=${TRUSTSTORE} -Djavax.net.ssl.trustStorePassword=changeit"' \
    'fi' \
    'exec java ${JAVA_OPTS:-} ${TRUSTSTORE_OPTS} -jar /app/app.jar "$@"' \
    > /app/entrypoint.sh \
    && chmod +x /app/entrypoint.sh \
    && chown app:app /app/entrypoint.sh

USER app
EXPOSE 8083

ENTRYPOINT ["/app/entrypoint.sh"]
