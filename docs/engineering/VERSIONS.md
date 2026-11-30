# Verified build versions

Java target and container runtime: 21. Local checks use installed JDK 21.0.8. Maven wrapper: 3.9.14, wrapper 3.3.4. Spring Boot: 4.1.3. Spring Cloud BOM: 2025.1.5. These versions were verified available from Maven Central; the official compatibility matrix maps Cloud 2025.1.2+ to Boot 4.1.x. Exact test and scan evidence is recorded in STATUS.

Security selection: initial Boot 3.5.16/Cloud 2025.0.3 passed local tests but Trivy 0.76.2 reported Critical Spring 6.2.19, Tomcat 10.1.55 and Netty 4.1.135 findings. That baseline was replaced rather than suppressing its security gate. Boot 4.1.3 manages Spring 7.0.11, Security 7.1.3, Tomcat 11.0.27 and Netty 4.2.20. Tests use Boot 4's modular test starters and Testcontainers 2.

Container tags: Maven 3.9.11/eclipsed-temurin-21 build image, Eclipse Temurin 21.0.13.1_2 JRE Alpine, PostgreSQL 17.12 Alpine, Redis 7.4.12 Alpine, Keycloak 26.8.2. Tags are fixed in Compose/Dockerfile, not `latest`; registry digests and vulnerability findings must be recorded by release CI before any staging rollout. Do not claim a fixed tag is immutable or free of vulnerabilities.

References: https://spring.io/projects/spring-cloud/ and https://docs.spring.io/spring-boot/3.5/system-requirements.html . Future service dependencies and provider models are selected when their milestone activates, not preinstalled for hypothetical use.
