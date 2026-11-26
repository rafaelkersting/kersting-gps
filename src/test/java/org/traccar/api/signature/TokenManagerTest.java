package org.traccar.api.signature;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.traccar.model.RevokedToken;
import org.traccar.storage.Storage;
import org.traccar.storage.query.Request;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TokenManagerTest {

    private final Storage storage = mock(Storage.class);
    private final TokenManager manager = new TokenManager(new ObjectMapper(), new CryptoManager(storage), storage);

    @Test
    void separatesLoginAndPasswordResetTokens() throws Exception {
        String sessionToken = manager.generateToken(18);
        String resetToken = manager.generatePasswordResetToken(18);

        assertEquals(18, manager.verifyToken(sessionToken).getUserId());
        assertThrows(SecurityException.class, () -> manager.consumePasswordResetToken(sessionToken));
        assertThrows(IOException.class, () -> manager.verifyToken(resetToken));
    }

    @Test
    void consumesResetTokenOnceAndExpiresQuickly() throws Exception {
        Instant issuedAt = Instant.now();
        String token = manager.generatePasswordResetToken(18);
        when(storage.addObject(any(RevokedToken.class), any(Request.class))).thenAnswer(invocation -> {
            RevokedToken revoked = invocation.getArgument(0);
            when(storage.getObject(eq(RevokedToken.class), any(Request.class))).thenReturn(revoked);
            return revoked.getId();
        });

        TokenManager.TokenData result = manager.consumePasswordResetToken(token);
        assertEquals(18, result.getUserId());
        assertTrue(result.getExpiration().before(Date.from(issuedAt.plus(Duration.ofMinutes(16)))));
        assertThrows(SecurityException.class, () -> manager.consumePasswordResetToken(token));
    }
}
