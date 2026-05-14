package com.dsptoolkit;

import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.stage.Stage;
import javafx.stage.Screen;
import javafx.geometry.Rectangle2D;

import java.io.IOException;
import java.net.URL;

/**
 * Application entry point. Loads the FXML-based dashboard
 * and applies the dark-mode stylesheet.
 */
public class App extends Application {

    @Override
    public void start(Stage stage) throws IOException {
        URL fxmlUrl = getClass().getResource("MainView.fxml");
        if (fxmlUrl == null) {
            throw new IOException("Cannot find MainView.fxml in resources.");
        }

        FXMLLoader loader = new FXMLLoader(fxmlUrl);
        Parent root = loader.load();

        Scene scene = new Scene(root, 1200, 800);

        // Apply stylesheet
        URL cssUrl = getClass().getResource("styles.css");
        if (cssUrl != null) {
            scene.getStylesheets().add(cssUrl.toExternalForm());
        }

        stage.setScene(scene);
        stage.setTitle("DSP ToolKit — Signal Analysis Dashboard");
        stage.setMinWidth(900);
        stage.setMinHeight(600);

        // Fail-safe: prevent OS window from stretching beyond screen bounds
        Rectangle2D bounds = Screen.getPrimary().getVisualBounds();
        stage.setMaxWidth(bounds.getWidth());
        stage.setMaxHeight(bounds.getHeight());

        stage.show();
    }

    public static void main(String[] args) {
        launch();
    }
}
