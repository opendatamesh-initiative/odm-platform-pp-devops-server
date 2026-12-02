package org.opendatamesh.platform.pp.devops;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableAsync
// Runs the @Scheduled methods. The only one is the HTTP pool's idle-connection monitor
// (RestTemplateConfiguration), which closes expired and idle connections every minute.
@EnableScheduling
public class DevOpsApplication {

	public static void main(String[] args) {
		SpringApplication.run(DevOpsApplication.class, args);
	}

}
