package com.banking.fastpay.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockMakers;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AuthControllerValidationTests {
	@Mock(mockMaker = MockMakers.SUBCLASS)
	private AuthService authService;

	@Test
	void validationFailurePreventsTheControllerFromCallingTheService() throws Exception {
		var mvc = MockMvcBuilders.standaloneSetup(new AuthController(authService)).build();
		String request = """
				{"email":"asha@example.com","password":"Abcd12","confirmPassword":"Efgh34"}
				""";

		mvc.perform(post("/fastpay/auth/register").contentType(MediaType.APPLICATION_JSON).content(request))
				.andExpect(status().isBadRequest())
				.andExpect(content().string("Passwords do not match."));

		verifyNoInteractions(authService);
	}
}
