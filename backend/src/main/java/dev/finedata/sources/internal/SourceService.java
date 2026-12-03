package dev.finedata.sources.internal;

import dev.finedata.connectors.Connector.*;
import dev.finedata.connectors.ConnectorManager;
import dev.finedata.sources.SourceReader;
import dev.finedata.sources.internal.SourceContracts.*;
import dev.finedata.web.ApiFailure;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class SourceService implements SourceReader {
    private final SourceRepository repository;
    private final ConnectorManager connectors;
    private final Diagnostics diagnostics;
    private final SecretCipher cipher;
    private final TransactionTemplate transactions;

    SourceService(SourceRepository repository, ConnectorManager connectors, Diagnostics diagnostics,
                  SecretCipher cipher, TransactionTemplate transactions) {
        this.repository = repository;
        this.connectors = connectors;
        this.diagnostics = diagnostics;
        this.cipher = cipher;
        this.transactions = transactions;
    }

    List<ConnectorManager.Capability> capabilities() { return connectors.capabilities(); }

    Listing<Source> list(String term, Status status, String engine, int page, int size) {
        var sort = Sort.by("name", "id");
        if (status == null) {
            var result = repository.search(term, engine, PageRequest.of(page, size, sort));
            return new Listing<>(result.stream().map(this::view).toList(), page, size, result.getTotalElements());
        }
        var results = repository.search(term, engine, Pageable.unpaged(sort)).stream().map(this::view)
                .filter(source -> source.status() == status).toList();
        return slice(results, page, size);
    }

    Source get(UUID id) { return view(row(id)); }

    @Transactional
    Source create(Save request) { return store(new SourceRow(UUID.randomUUID(), Instant.now()), request); }

    @Transactional
    Source replace(UUID id, Save request) { return store(row(id), request); }

    private Source store(SourceRow row, Save request) {
        var input = request.configuration();
        var config = input.config();
        connectors.validate(config);
        var date = diagnostics.verified(request.testId(), config);
        row.replace(input.name().strip(), config, cipher.encrypt(row.id, config.password()), date);
        return view(repository.save(row));
    }

    @Transactional
    void delete(UUID id) {
        repository.delete(row(id));
    }

    Diagnostics.Result test(Input input) { return diagnostics.start(input.config(), null, null); }

    Diagnostics.Result retest(UUID id) {
        var row = row(id);
        Long version = row.version;
        return diagnostics.start(row.config(cipher), id, result -> transactions.executeWithoutResult(transaction ->
                repository.applyTest(id, version, "SUCCEEDED".equals(result.status()) ? Status.CONNECTED : Status.FAILED,
                        Instant.now(), result.error() == null ? "Connexion vérifiée." : result.error().getDetail())));
    }

    Diagnostics.Result readTest(UUID id) { return diagnostics.read(id); }
    Diagnostics.Result cancelTest(UUID id) { return diagnostics.cancel(id); }

    List<String> schemas(UUID id) { return connectors.schemas(row(id).config(cipher)); }
    Listing<Table> tables(UUID id, String schema, String term, int page, int size) {
        String normalized = term.toLowerCase(Locale.ROOT);
        var tables = connectors.tables(row(id).config(cipher)).stream()
                .filter(table -> schema == null || table.schema().equals(schema))
                .filter(table -> table.name().toLowerCase(Locale.ROOT).contains(normalized)).toList();
        return slice(tables, page, size);
    }
    Table table(UUID id, String tableId) { return connectors.table(row(id).config(cipher), tableId); }
    List<Column> columns(UUID id, String tableId) { return connectors.columns(row(id).config(cipher), tableId); }
    ResultRows preview(UUID id, String tableId, int limit) {
        return connectors.preview(row(id).config(cipher), tableId, limit);
    }

    @Override
    public <T> T scan(UUID id, String tableId, List<String> columns, int fetchSize, int limit,
                      List<String> orderColumns, ConnectorManager.Projection<T> projection) {
        return connectors.scan(row(id).config(cipher), tableId, columns, fetchSize, limit, orderColumns, projection);
    }

    private SourceRow row(UUID id) {
        return repository.findById(id).orElseThrow(() ->
                new ApiFailure(HttpStatus.NOT_FOUND, "SOURCE_NOT_FOUND", "Cette source n’existe plus."));
    }

    private Source view(SourceRow row) { return Source.from(row, diagnostics.testing(row.id)); }

    private static <T> Listing<T> slice(List<T> list, int page, int size) {
        int start = (int) Math.min((long) page * size, list.size());
        int end = Math.min(start + size, list.size());
        return new Listing<>(list.subList(start, end), page, size, list.size());
    }
}
