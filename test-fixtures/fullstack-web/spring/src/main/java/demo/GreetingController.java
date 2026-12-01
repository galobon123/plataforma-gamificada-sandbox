package demo;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** The web layer of the fixture: what the hidden test calls over loopback. */
@RestController
public class GreetingController {

    /**
     * Answers the greeting of a name.
     *
     * @param name the name the caller greets
     * @return the greeting
     */
    @GetMapping("/greet")
    public ResponseEntity<Map<String, String>> greet(String name) {
        return ResponseEntity.ok(Map.of("greeting", "Hello, " + name + "!"));
    }
}
