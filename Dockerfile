# 1단계: JDK로 실행 JAR만 만든다 (테스트는 로컬·CI의 gradle build에서 이미 돌림)
FROM eclipse-temurin:17-jdk AS builder
WORKDIR /app

COPY gradlew build.gradle settings.gradle ./
COPY gradle/wrapper/ gradle/wrapper/
COPY src/main/ src/main/

RUN chmod +x gradlew \
    && ./gradlew bootJar --no-daemon \
    && cp build/libs/*.jar /app/app.jar

# 2단계: JRE만 있는 가벼운 실행 이미지
FROM eclipse-temurin:17-jre
WORKDIR /app

# root가 아닌 일반 사용자로 실행
RUN useradd --create-home --shell /usr/sbin/nologin spring
COPY --from=builder --chown=spring:spring /app/app.jar app.jar
USER spring

# 컨테이너 내부 포트 (팀 규칙: Java 서비스는 8080)
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
