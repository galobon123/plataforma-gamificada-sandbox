package demo;

import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Fixture that cannot compile: the runner must report it as a compilation failure of the submission, not as an
 * infrastructure error. This file is the only one of its bundle.
 */
@SpringBootApplication
public class Application {

    public static void main(String[] args) {
        thisIsNotDefinedAnywhere();
    }
}
