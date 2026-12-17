FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src src
RUN mvn -B -q package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 1001 archiver && mkdir /app/media && chown archiver /app/media
COPY --from=build /app/target/telegram-chat-archiver.jar app.jar
USER archiver
VOLUME /app/media
ENTRYPOINT ["java", "-jar", "app.jar"]
