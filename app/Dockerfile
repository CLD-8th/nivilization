# 서버와 화면을 한 이미지에 담는다. 두 클러스터(EKS, 온프레미스)가 같은 이미지를 쓰고 환경은 APP_ENVIRONMENT로만 구분한다.
# 빌드: docker build --build-arg GIT_SHA=<커밋 앞 7자리> -t nivilization .
# EKS 노드와 온프레미스 VM은 x86이라 맥(arm)에서 올릴 이미지는 --platform linux/amd64로 만든다.

# 1단계: 화면 빌드
FROM node:22-alpine AS web
WORKDIR /web
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

# 2단계: 서버 빌드. 화면 결과를 서버의 static 폴더에 넣어 한 파일(jar)로 만든다
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY server/gradlew server/settings.gradle server/build.gradle ./
COPY server/gradle ./gradle
RUN chmod +x gradlew
COPY server/src ./src
COPY --from=web /web/dist ./src/main/resources/static
# 버전은 두 클러스터가 같은 이미지를 쓰는지 확인하는 값이다(응답 헤더 X-App-Version)
ARG GIT_SHA=0.0.1-SNAPSHOT
RUN ./gradlew --no-daemon bootJar -x test -PappVersion=${GIT_SHA} \
    && find build/libs -name '*.jar' ! -name '*-plain.jar' -exec cp {} /app.jar \;

# 3단계: 실행. 비루트 사용자(10001)로 돌린다(매니페스트의 runAsUser와 같은 값)
FROM eclipse-temurin:21-jre
RUN groupadd -g 10001 app && useradd -u 10001 -g 10001 -r -s /usr/sbin/nologin app
WORKDIR /app
COPY --from=build /app.jar /app/app.jar
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
