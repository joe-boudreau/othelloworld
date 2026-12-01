FROM amazoncorretto:21 AS build
RUN yum install -y findutils && yum clean all
WORKDIR /src
COPY . .
RUN --mount=type=cache,target=/root/.gradle ./gradlew buildFatJar --no-daemon

FROM amazoncorretto:21 AS runtime
EXPOSE 8080
COPY --from=build /src/build/libs/*-all.jar /app/othelloworld.jar
ENTRYPOINT ["java","-jar","/app/othelloworld.jar"]
