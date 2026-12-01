# deploy.yml이 ./gradlew bootJar로 만든 jar를 담는다. 빌드는 이미지 밖(Actions)에서 한다.
# JVM은 HotSpot(Temurin) 대신 OpenJ9(IBM Semeru). 같은 jar에서 메모리를 덜 쓴다. 근거는 docs/implementation/deployment.md의 "dev 서버 메모리".
FROM ibm-semeru-runtimes:open-21-jre

WORKDIR /app

COPY build/libs/*-SNAPSHOT.jar app.jar

# GCP e2-micro(1GB)에서 Postgres·nginx와 같이 돌리기 위한 설정
# -Xtune:virtualized: JIT를 덜 공격적으로 돌려 CPU·메모리를 아낀다.
# IdleTuning*: 요청 없이 60초가 지나면 GC 후 빈 힙을 OS에 돌려준다.
ENV JAVA_OPTS="-Xms64m -Xmx256m -Xtune:virtualized -XX:+IdleTuningGcOnIdle -XX:IdleTuningMinIdleWaitTime=60"

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
