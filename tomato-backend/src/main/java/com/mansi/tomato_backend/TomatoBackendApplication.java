package com.mansi.tomato_backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class TomatoBackendApplication {

	public static void main(String[] args) {
		SpringApplication.run(TomatoBackendApplication.class, args);
	}

}
