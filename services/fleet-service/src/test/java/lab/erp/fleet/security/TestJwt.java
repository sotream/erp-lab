package lab.erp.fleet.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** Test token minter and the decoder that trusts only {@link #REALM_KEY} and {@link #ISSUER}. */
public final class TestJwt {

    /** Tenant of every token unless a test asks for another (ADR 0023: the default tenant). */
    public static final String TENANT = "acme";

    public static final String ISSUER = "http://localhost:8180/realms/erp-lab";

    static final KeyPair REALM_KEY = newKey();
    static final KeyPair OTHER_KEY = newKey();

    private TestJwt() {}

    static KeyPair newKey() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            return g.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Valid token signed with the realm key. */
    public static String token(String user, String... roles) {
        return mint(REALM_KEY, ISSUER, Instant.now().plusSeconds(300), user, roles);
    }

    /** Valid token of another tenant than the default one ({@link #TENANT}). */
    public static String forTenant(String tenant, String user, String... roles) {
        return mint(REALM_KEY, ISSUER, Instant.now().plusSeconds(300), tenant, user, roles);
    }

    /** Valid token without a tenant_id claim. */
    public static String withoutTenant(String user, String... roles) {
        return mint(REALM_KEY, ISSUER, Instant.now().plusSeconds(300), null, user, roles);
    }

    /** Signed by a key the decoder does not trust. */
    public static String wrongKey(String user, String... roles) {
        return mint(OTHER_KEY, ISSUER, Instant.now().plusSeconds(300), user, roles);
    }

    public static String wrongIssuer(String user, String... roles) {
        return mint(REALM_KEY, "http://evil.example/realms/erp-lab", Instant.now().plusSeconds(300), user, roles);
    }

    public static String expired(String user, String... roles) {
        return mint(REALM_KEY, ISSUER, Instant.now().minusSeconds(3600), user, roles);
    }

    /** Valid token without a preferred_username claim. */
    public static String withoutUsername(String... roles) {
        try {
            Instant exp = Instant.now().plusSeconds(300);
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(ISSUER)
                    .subject(UUID.randomUUID().toString())
                    .claim("tenant_id", TENANT)
                    .claim("realm_access", Map.of("roles", List.of(roles)))
                    .issueTime(Date.from(exp.minusSeconds(300)))
                    .expirationTime(Date.from(exp))
                    .build();
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
            jwt.sign(new RSASSASigner((RSAPrivateKey) REALM_KEY.getPrivate()));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String mint(KeyPair key, String issuer, Instant exp, String user, String... roles) {
        return mint(key, issuer, exp, TENANT, user, roles);
    }

    static String mint(KeyPair key, String issuer, Instant exp, String tenant, String user, String... roles) {
        try {
            JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                    .issuer(issuer)
                    .subject(UUID.nameUUIDFromBytes(user.getBytes()).toString())
                    .claim("preferred_username", user)
                    .claim("realm_access", Map.of("roles", List.of(roles)))
                    .issueTime(Date.from(exp.minusSeconds(300)))
                    .expirationTime(Date.from(exp));
            if (tenant != null) claims.claim("tenant_id", tenant);
            return sign(key, claims.build());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sign(KeyPair key, JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
            jwt.sign(new RSASSASigner((RSAPrivateKey) key.getPrivate()));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {
        @Bean
        JwtDecoder jwtDecoder() {
            NimbusJwtDecoder d = NimbusJwtDecoder.withPublicKey((RSAPublicKey) REALM_KEY.getPublic()).build();
            d.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
            return d;
        }
    }
}
