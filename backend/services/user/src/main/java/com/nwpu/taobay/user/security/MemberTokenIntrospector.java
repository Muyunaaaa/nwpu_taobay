package com.nwpu.taobay.user.security;

import com.nwpu.taobay.user.profile.MemberProfiles;
import feign.FeignException;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OAuth2IntrospectionException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.stereotype.Service;

@Service
public class MemberTokenIntrospector implements OpaqueTokenIntrospector {
    private final AuthSessionsClient auth;
    private final MemberProfiles members;
    private final String serviceToken;

    public MemberTokenIntrospector(AuthSessionsClient auth, MemberProfiles members,
            @Value("${login.service-token:}") String serviceToken) {
        this.auth = auth;
        this.members = members;
        this.serviceToken = serviceToken;
    }

    @Override
    public OAuth2AuthenticatedPrincipal introspect(String token) {
        if (token == null || !token.matches("[a-f0-9]{32}\\.[a-f0-9]{64}")) throw invalid();
        if (serviceToken.length() < 32) throw unavailable();
        try {
            var inspection = auth.inspect(serviceToken, new AuthSessionsClient.Token(token));
            if (inspection == null || inspection.active() == null) throw unavailable();
            if (!inspection.active()) throw invalid();
            long id = Long.parseLong(inspection.memberId());
            if (id <= 0) throw unavailable();
            var profile = members.findActive(id).orElseThrow(MemberTokenIntrospector::invalid);
            return new DefaultOAuth2AuthenticatedPrincipal(profile.memberId(), Map.of("memberProfile", profile),
                    AuthorityUtils.createAuthorityList("ROLE_MEMBER"));
        } catch (FeignException | DataAccessException | NumberFormatException failure) {
            throw unavailable();
        }
    }

    private static BadOpaqueTokenException invalid() { return new BadOpaqueTokenException("Invalid or expired member session"); }
    private static OAuth2IntrospectionException unavailable() {
        return new OAuth2IntrospectionException("Member authentication unavailable");
    }
}
