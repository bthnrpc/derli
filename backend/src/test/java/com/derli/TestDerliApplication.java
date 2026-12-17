package com.derli;

import org.springframework.boot.SpringApplication;

public class TestDerliApplication {

	public static void main(String[] args) {
		SpringApplication.from(DerliApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
