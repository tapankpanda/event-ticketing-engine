package com.tapan.eventticketingengine;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class EventTicketingEngineApplication {

	public static void main(String[] args) {
		SpringApplication.run(EventTicketingEngineApplication.class, args);
	}

}
