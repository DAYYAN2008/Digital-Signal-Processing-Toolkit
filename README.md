# DSP ToolKit

A JavaFX project setup with JavaFX 21.

## Requirements
- JDK 17 or higher (Detected: JDK 17)
- Maven (or an IDE like IntelliJ/VS Code with Maven support)

## Getting Started

1. **Build the project:**
   ```bash
   .\mvnw clean compile
   ```

2. **Run the application:**
   ```bash
   .\mvnw javafx:run
   ```

## Project Structure
- `src/main/java/com/dsptoolkit/App.java`: Main Application class.
- `src/main/java/com/dsptoolkit/Main.java`: Launcher class to bypass modularity issues if running as a JAR.
- `pom.xml`: Maven configuration with JavaFX 21 dependencies.
