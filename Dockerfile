FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY . .
RUN ./mvnw -B -q -DskipTests -Dspotless.check.skip -Dspotbugs.skip -Dmaven.javadoc.skip=true package

FROM eclipse-temurin:21-jre
RUN apt-get update && apt-get install -y --no-install-recommends git && rm -rf /var/lib/apt/lists/*
RUN useradd --system --create-home supplyguard
WORKDIR /app
COPY --from=build /app/target/supplyguard.jar .
COPY policies policies
USER supplyguard
ENTRYPOINT ["java", "-ea", "-jar", "/app/supplyguard.jar"]
CMD ["run", "--config", "/app/config.yaml"]
