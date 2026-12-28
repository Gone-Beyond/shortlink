package com.beyond.shortlink.controller;

import com.beyond.shortlink.common.biz.user.UserTransmitFilter;
import com.beyond.shortlink.dto.resp.UserDTO;
import com.beyond.shortlink.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UserControllerPathTest {

    private static final String SECRET = "test-gateway-secret";

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        UserService userService = mock(UserService.class);

        when(userService.hasUsername("alice")).thenReturn(true);

        UserDTO user = new UserDTO();

        user.setUsername("alice");

        when(userService.getUserByUsername("alice")).thenReturn(user);

        mockMvc = MockMvcBuilders
                .standaloneSetup(new UserController(userService))
                .addFilters(new UserTransmitFilter(SECRET))
                .build();
    }

    @Test
    void usernameAvailabilityIsPublic() throws Exception {

        mockMvc.perform(
                        get("/api/short-link/admin/v1/user/has-username")
                                .header("X-Gateway-Secret", SECRET)
                                .param("username", "alice")
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data").value(true));
    }

    @Test
    void userDetailsRequireIdentity() throws Exception {

        String[] paths = {
                "/api/short-link/admin/v1/user/alice",
                "/api/short-link/admin/v1/actual/user/alice"
        };

        for (String path : paths) {

            mockMvc.perform(
                            get(path)
                                    .header("X-Gateway-Secret", SECRET)
                    )
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("A000200"));

            mockMvc.perform(
                            get(path)
                                    .header("X-Gateway-Secret", SECRET)
                                    .header("X-User-Id", "123")
                                    .header("X-User-Name", "alice")
                    )
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.username").value("alice"));
        }
    }
}
