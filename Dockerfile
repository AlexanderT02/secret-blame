# JVM image. Alternatives without this file:
#   mvn spring-boot:build-image              (Buildpacks, JVM)
#   mvn -Pnative spring-boot:build-image     (Buildpacks, GraalVM native)
FROM maven:3-eclipse-temurin-25 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src src
RUN mvn -q -B package -DskipTests \
 && java -Djarmode=tools -jar target/secret-blame-*.jar extract --layers --launcher --destination /app

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /app/dependencies/ ./
COPY --from=build /app/spring-boot-loader/ ./
COPY --from=build /app/snapshot-dependencies/ ./
COPY --from=build /app/application/ ./
USER 65532:65532
EXPOSE 8443 8081
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
