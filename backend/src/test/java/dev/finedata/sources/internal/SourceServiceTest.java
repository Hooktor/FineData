package dev.finedata.sources.internal;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import dev.finedata.connectors.ConnectorManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SourceServiceTest {
    @Test void createRequiresMatchingDiagnosticAndStoresOnlyCiphertext() throws Exception {
        var repository = mock(SourceRepository.class);
        var connectors = mock(ConnectorManager.class);
        var diagnostics = mock(Diagnostics.class);
        var cipher = new SecretCipher(java.util.Base64.getEncoder().encodeToString(new byte[32]));
        var service = new SourceService(repository, connectors, diagnostics, cipher, mock(TransactionTemplate.class));
        var input = new SourceContracts.Input("sqlserver","Unit fixture","localhost",1433,"test","reader",
                "test-only-password",true,false,5);
        var id = UUID.randomUUID();
        var time = Instant.now();
        when(diagnostics.verified(id,input.config())).thenReturn(time);
        when(repository.save(any(SourceRow.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var source = service.create(new SourceContracts.Save(input,id));
        var saved = org.mockito.ArgumentCaptor.forClass(SourceRow.class);
        verify(repository).save(saved.capture());
        assertThat(source.lastTestAt()).isEqualTo(time);
        assertThat(new String(saved.getValue().encryptedPassword,java.nio.charset.StandardCharsets.UTF_8))
                .doesNotContain(input.password());
        assertThat(cipher.decrypt(source.id(),saved.getValue().encryptedPassword)).isEqualTo(input.password());
        assertThatThrownBy(() -> cipher.decrypt(UUID.randomUUID(), saved.getValue().encryptedPassword))
                .isInstanceOf(IllegalStateException.class);
        verify(diagnostics).verified(id,input.config());
    }
}
