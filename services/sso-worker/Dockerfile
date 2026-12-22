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
    && ./mvnw -B -pl services/sso-worker -am dependency:go-offline

COPY services/sso-worker/src services/sso-worker/src
RUN ./mvnw -B -pl services/sso-worker -am package -DskipTests \
    && cp services/sso-worker/target/sso-worker-*.jar /workspace/app.jar

FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

RUN addgroup -S app && adduser -S -G app app

COPY --from=build --chown=app:app /workspace/app.jar /app/app.jar

USER app
EXPOSE 8082

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
