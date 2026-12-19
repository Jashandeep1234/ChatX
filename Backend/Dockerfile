FROM maven:3.9-eclipse-temurin-21 AS build

WORKDIR /app

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

# Give Maven wrapper execution permission FIRST
RUN chmod +x mvnw

# Now execute Maven wrapper
RUN ./mvnw -B -q dependency:go-offline

COPY src/ src/

RUN ./mvnw -B -DskipTests package


FROM eclipse-temurin:21-jre

WORKDIR /app

RUN useradd -m appuser && mkdir -p /var/chatx-uploads && chown appuser /var/chatx-uploads

COPY --from=build /app/target/*.jar app.jar

USER appuser

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]