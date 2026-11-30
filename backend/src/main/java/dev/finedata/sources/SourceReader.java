package dev.finedata.sources;

import dev.finedata.connectors.ConnectorManager.Projection;
import java.util.List;
import java.util.UUID;

public interface SourceReader {
    <T> T scan(UUID source, String table, List<String> columns, int fetchSize, int limit,
               List<String> orderColumns, Projection<T> projection);
}
