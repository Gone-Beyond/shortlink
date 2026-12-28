package com.beyond.shortlink.common.biz.user;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserTransmitFilterTest {

    private static final String SECRET = "test-gateway-secret";

    private UserTransmitFilter filter;

    private FilterChain filterChain;

    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {

        filter = new UserTransmitFilter(SECRET);

        filterChain = mock(FilterChain.class);

        response = new MockHttpServletResponse();
    }

    @AfterEach
    void cleanUp() {
        UserContext.removeUser();
    }

    @ParameterizedTest
    @CsvSource({
            "POST, /api/short-link/admin/v1/user/login",
            "GET, /api/short-link/admin/v1/user/has-username",
            "POST, /api/short-link/admin/v1/user"
    })
    void publicEndpointsDoNotRequireUserIdentity(
            String method,
            String uri
    ) throws Exception {

        MockHttpServletRequest request =
                new MockHttpServletRequest(method, uri);

        request.addHeader("X-Gateway-Secret", SECRET);

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);

        assertNull(UserContext.getUsername());
    }

    @Test
    void rejectsRequestWithoutGatewaySecret() throws Exception {

        MockHttpServletRequest request =
                new MockHttpServletRequest(
                        "GET",
                        "/api/short-link/admin/v1/group"
                );

        request.addHeader("X-User-Id", "123");
        request.addHeader("X-User-Name", "alice");

        filter.doFilter(request, response, filterChain);

        assertEquals(403, response.getStatus());

        verifyNoInteractions(filterChain);
    }

    @Test
    void rejectsInvalidGatewaySecret() throws Exception {

        MockHttpServletRequest request =
                new MockHttpServletRequest(
                        "GET",
                        "/api/short-link/admin/v1/group"
                );

        request.addHeader("X-Gateway-Secret", "invalid");

        filter.doFilter(request, response, filterChain);

        assertEquals(403, response.getStatus());

        verifyNoInteractions(filterChain);
    }

    @ParameterizedTest
    @CsvSource({
            "GET, /api/short-link/admin/v1/group",
            "POST, /api/short-link/admin/v1/group",
            "PUT, /api/short-link/admin/v1/user",
            "GET, /api/short-link/admin/v1/user/login",
            "POST, /api/short-link/admin/v1/user/has-username",
            "POST, /api/short-link/admin/v1/user/login/extra"
    })
    void protectedEndpointsRequireIdentity(
            String method,
            String uri
    ) throws Exception {

        MockHttpServletRequest request =
                new MockHttpServletRequest(method, uri);

        request.addHeader("X-Gateway-Secret", SECRET);

        filter.doFilter(request, response, filterChain);

        assertEquals(401, response.getStatus());

        verifyNoInteractions(filterChain);
    }

    @Test
    void validIdentityPopulatesAndClearsContext() throws Exception {

        filter.doFilter(
                authenticatedRequest(),
                response,
                (request, result) -> {

                    assertEquals("alice", UserContext.getUsername());

                    assertEquals(123L, UserContext.getUserId());
                }
        );

        assertNull(UserContext.getUsername());

        assertNull(UserContext.getUserId());
    }

    @Test
    void downstreamExceptionAlsoClearsContext() {

        assertThrows(ServletException.class, () ->

                filter.doFilter(
                        authenticatedRequest(),
                        response,
                        (request, result) -> {

                            assertEquals(
                                    "alice",
                                    UserContext.getUsername()
                            );

                            throw new ServletException("模拟下游异常");
                        }
                )
        );

        assertNull(UserContext.getUsername());

        assertNull(UserContext.getUserId());
    }

    private MockHttpServletRequest authenticatedRequest() {

        MockHttpServletRequest request =
                new MockHttpServletRequest(
                        "GET",
                        "/api/short-link/admin/v1/group"
                );

        request.addHeader("X-Gateway-Secret", SECRET);

        request.addHeader("X-User-Id", "123");

        request.addHeader("X-User-Name", "alice");

        return request;
    }
}
