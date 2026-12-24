# Derlip'in sunucu görüntüsü: kaynaktan derler (arayüz + jar), çalıştırırken yalnızca Java kalır.
# Derleme bağlamı deponun köküdür:  docker build -f tools/bulut/Dockerfile .
FROM node:20-bookworm-slim AS arayuz
WORKDIR /is/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

FROM eclipse-temurin:21-jdk AS sunucu
WORKDIR /is
COPY backend/ backend/
COPY --from=arayuz /is/frontend/dist frontend/dist
RUN cd backend && chmod +x gradlew && ./gradlew bootJar -x test --no-daemon -q

FROM eclipse-temurin:21-jre
# Belgelerin PDF'i için yazı tipi jar'ın içindedir; ayrıca paket gerekmez. Uygulama yetkisiz kullanıcıyla çalışır
RUN useradd --system --uid 10001 --home /uygulama derlip && mkdir -p /uygulama/dosyalar && chown -R derlip /uygulama
WORKDIR /uygulama
COPY --from=sunucu /is/backend/build/libs/derli.jar derli.jar
USER derlip
ENV TZ=Europe/Istanbul
EXPOSE 8095
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-Duser.timezone=Europe/Istanbul", "-jar", "derli.jar"]
