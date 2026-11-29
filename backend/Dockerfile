FROM gradle:8.9-jdk17 AS build
WORKDIR /workspace
COPY backend ./backend
RUN gradle -p backend --no-daemon installDist

FROM eclipse-temurin:17-jre
WORKDIR /opt/family-safety
COPY --from=build /workspace/backend/build/install/family-safety-backend/ ./
EXPOSE 8080
USER 10001
ENTRYPOINT ["/opt/family-safety/bin/backend"]
