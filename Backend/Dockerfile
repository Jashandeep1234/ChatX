
FROM maven:3.9-eclipse-temurin-21 AS build

WORKDIR /app

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

# Give Maven wrapper execution permission
RUN chmod +x mvnw

# Download dependencies
RUN ./mvnw -B -q dependency:go-offline

# Copy source code and build
COPY src/ src/

RUN ./mvnw -B -DskipTests package


# ================= RUNTIME STAGE =================

FROM eclipse-temurin:21-jre

WORKDIR /app

# Create application user and upload directories
RUN useradd -m appuser \
    && mkdir -p /app/uploads /var/chatx-uploads \
    && chown -R appuser:appuser /app/uploads /var/chatx-uploads

# Copy the built JAR
COPY --from=build /app/target/*.jar app.jar

# Run as non-root user
USER appuser

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
