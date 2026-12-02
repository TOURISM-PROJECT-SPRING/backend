package com.example.spring_boot_project_api.service;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import com.example.spring_boot_project_api.config.CorsConfig;
import com.example.spring_boot_project_api.config.SecurityConfig;
import com.example.spring_boot_project_api.config.WebSocketConfig;
import com.example.spring_boot_project_api.controller.AuthController;
import com.example.spring_boot_project_api.controller.OwnerDashboardController;
import com.example.spring_boot_project_api.dto.response.ConnectedAccountsResponse;
import com.example.spring_boot_project_api.exception.GlobalExceptionHandler;
import com.example.spring_boot_project_api.model.Users;
import com.example.spring_boot_project_api.repository.UserRepository;
import com.example.spring_boot_project_api.security.AppUserDetails;
import com.example.spring_boot_project_api.security.AppUserDetailsService;
import com.example.spring_boot_project_api.security.JwtService;
import com.example.spring_boot_project_api.security.RestAccessDeniedHandler;
import com.example.spring_boot_project_api.security.RestAuthenticationEntryPoint;
import com.example.spring_boot_project_api.security.TokenBlacklistService;

import tools.jackson.databind.ObjectMapper;

@SpringJUnitWebConfig(FacebookLinkSecurityTest.MvcConfig.class)
@TestPropertySource(properties = {
        "jwt.secret=test-only-signing-key-with-at-least-32-bytes",
        "jwt.expiration-ms=60000",
        "app.cors.allowed-origins=https://staging.example.com, https://qa.example.com"
})
class FacebookLinkSecurityTest {

    private static final String LINK = "/api/auth/social/facebook/link";
    private static final String STAGING_ORIGIN = "https://staging.example.com";
    private static final String AVAILABILITY = "/api/owner/services/FOOD/1/availability";

    @Configuration
    @EnableWebMvc
    @Import({SecurityConfig.class, CorsConfig.class, WebSocketConfig.class,
            AuthController.class, OwnerDashboardController.class, JwtService.class, GlobalExceptionHandler.class,
            RestAuthenticationEntryPoint.class, RestAccessDeniedHandler.class})
    static class MvcConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }
    }

    @Autowired private WebApplicationContext context;
    @Autowired private JwtService jwtService;
    @MockitoBean private AuthService authService;
    @MockitoBean private OwnerDashboardService ownerDashboardService;
    @MockitoBean private OwnerAccessControlService ownerAccessControlService;
    @MockitoBean private UserRepository userRepository;
    @MockitoBean private AppUserDetailsService userDetailsService;
    @MockitoBean private TokenBlacklistService blacklist;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void missingAndInvalidApplicationTokensCannotReachLinking() throws Exception {
        mvc.perform(post(LINK).header(HttpHeaders.ORIGIN, STAGING_ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"meta-token\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, STAGING_ORIGIN));
        mvc.perform(post(LINK).header("Authorization", "Bearer bogus.jwt.signature")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"meta-token\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/social/connections")).andExpect(status().isUnauthorized());
        verifyNoInteractions(authService);
    }

    @Test
    void validApplicationTokenCanReachLinking() throws Exception {
        var owner = new Users();
        owner.setId(1L);
        owner.setUsername("owner");
        owner.setFullname("Owner");
        when(userDetailsService.loadUserByUsername("owner"))
                .thenReturn(new AppUserDetails(1L, "owner", "password", List.of()));
        when(authService.linkFacebook(any())).thenReturn(new ConnectedAccountsResponse(List.of("facebook"), null));

        mvc.perform(post(LINK).header("Authorization", "Bearer " + jwtService.generateRecentlyAuthenticatedToken(owner))
                        .header(HttpHeaders.ORIGIN, STAGING_ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"meta-token\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, STAGING_ORIGIN))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
        verify(authService).linkFacebook(any());
    }

    @Test
    void trustedOriginCanPreflightOwnerPatchWithBearerAndJsonHeadersWithoutJwt() throws Exception {
        mvc.perform(options(AVAILABILITY).header(HttpHeaders.ORIGIN, STAGING_ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "PATCH")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, STAGING_ORIGIN))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, containsString("PATCH")))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsString("authorization")))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsString("content-type")))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
        mvc.perform(patch(AVAILABILITY).header(HttpHeaders.ORIGIN, STAGING_ORIGIN))
                .andExpect(status().isUnauthorized());
        mvc.perform(patch(AVAILABILITY).header(HttpHeaders.ORIGIN, STAGING_ORIGIN)
                        .with(user("tourist").roles("TOURIST")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(blacklist, userDetailsService, ownerDashboardService);
    }

    @Test
    void secondTrustedOriginCanPreflightAuthRequests() throws Exception {
        String qaOrigin = "https://qa.example.com";
        mvc.perform(options(LINK).header(HttpHeaders.ORIGIN, qaOrigin)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, qaOrigin));
    }

    @Test
    void untrustedAndOpaqueOriginsAreRejected() throws Exception {
        for (String origin : List.of("https://unlisted.example.com", "https://staging.example.com.evil.test", "null")) {
            mvc.perform(options(LINK).header(HttpHeaders.ORIGIN, origin)
                            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                    .andExpect(status().isForbidden())
                    .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
            mvc.perform(post(LINK).header(HttpHeaders.ORIGIN, origin))
                    .andExpect(status().isForbidden())
                    .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
        }
        verifyNoInteractions(authService);
    }

    @Test
    void sockJsUsesTheSameOriginAllowlist() throws Exception {
        mvc.perform(get("/ws-tourism/info").header(HttpHeaders.ORIGIN, STAGING_ORIGIN))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, STAGING_ORIGIN));
        mvc.perform(get("/ws-tourism/info").header(HttpHeaders.ORIGIN, "https://unlisted.example.com"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }
}
