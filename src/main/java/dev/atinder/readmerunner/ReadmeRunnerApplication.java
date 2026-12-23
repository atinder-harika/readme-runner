package dev.atinder.readmerunner;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ReadmeRunnerApplication {

    public static void main(String[] args) {
        SpringApplication.run(ReadmeRunnerApplication.class, args);
    }
}
