# Build the jar first: mvn package
FROM eclipse-temurin:25-jre AS site
WORKDIR /app
COPY target/readme-runner-*.jar app.jar
USER 1000
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-jar", "app.jar"]

# The worker controls its sandbox host with the docker command.
FROM site AS worker
COPY --from=docker:29-cli /usr/local/bin/docker /usr/local/bin/docker
ENV SPRING_PROFILES_ACTIVE=worker SANDBOX_DOCKER=docker
