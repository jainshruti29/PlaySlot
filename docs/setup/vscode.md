# PlaySlot in VS Code

Open the PlaySlot folder and install the workspace recommendations from the Extensions view. The Java pack includes Maven support, Java debugging, and the test runner. The Spring Boot pack adds configuration support and the Boot Dashboard. VS Code includes Git and TypeScript support. [VS Code Java projects](https://code.visualstudio.com/docs/java/java-project) · [Spring Boot in VS Code](https://code.visualstudio.com/docs/java/java-spring-boot)

## Backend

Run `java -version` and `mvn -version` in the integrated terminal. Maven should report Java 21. Once a `pom.xml` exists, use **Java: Import Java Projects in Workspace** if VS Code does not discover it. Use **Java: Configure Java Runtime** to check the JDK. Keep machine-specific JDK paths in VS Code User Settings. The Maven build will declare the project Java version. Use the Maven Wrapper once available and the Spring Boot Dashboard to run or debug a Boot module. [Java runtime configuration](https://code.visualstudio.com/docs/java/java-project#_configure-runtime-for-projects)

## Frontend

Run `node --version` and `npm.cmd --version` in Windows PowerShell. Once the React package has a lockfile, run `npm ci` in its directory. Open a TypeScript file and use **TypeScript: Select TypeScript Version → Use Workspace Version** once the package supplies TypeScript. Use the package scripts to run the development server and checks.

## Formatting, Git, and containers

- Java uses four spaces through the shared Eclipse formatter profile. JavaScript, TypeScript, JSX, and TSX use Prettier on save with two-space indentation from `.editorconfig`. Text uses LF, with Windows batch scripts using CRLF. Git applies the repository's `.gitattributes` at check-in and checkout.
- Use the built-in **Source Control** view to review diffs. The repository allows only the three shared VS Code files under `.vscode/`. Local launch files and tasks are ignored. Keep machine-specific paths in User Settings and credentials in ignored configuration or a secret store.
- Docker and WSL setup is deferred. When needed, install the optional **Container Tools** extension (`ms-azuretools.vscode-containers`) for Dockerfiles, Compose, and container management. Running containers requires a separately available Docker engine. [VS Code Container Tools](https://code.visualstudio.com/docs/containers/overview)

Application import, launch, and debugging can be verified when the backend and frontend build manifests exist.
