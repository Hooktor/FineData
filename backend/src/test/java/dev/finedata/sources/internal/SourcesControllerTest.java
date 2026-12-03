package dev.finedata.sources.internal;

import java.util.List;
import dev.finedata.connectors.ConnectorManager.Capability;
import dev.finedata.connectors.ConnectorManager.Mode;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SourcesControllerTest {
    @Test void listsCapabilitiesAndRejectsInvalidSource() throws Exception {
        var service = mock(SourceService.class);
        when(service.capabilities()).thenReturn(List.of(new Capability("sqlserver","SQL Server",1433,true,true,
                List.of(Mode.JDBC_BATCH))));
        var mvc = MockMvcBuilders.standaloneSetup(new SourcesController(service)).build();
        mvc.perform(get("/api/v1/connectors")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].engine").value("sqlserver"))
                .andExpect(jsonPath("$[0].modes[0]").value("JDBC_BATCH"));
        mvc.perform(post("/api/v1/connection-tests").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        verify(service,never()).test(any());
    }
}
