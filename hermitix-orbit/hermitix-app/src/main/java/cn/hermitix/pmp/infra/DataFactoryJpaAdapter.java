package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.testing.DataFactoryService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface DslScriptJpaRepository extends JpaRepository<DataFactoryEntities.DslScriptEntity, String> {
}

interface PoolEntryJpaRepository extends JpaRepository<DataFactoryEntities.PoolEntryEntity, String> {

    List<DataFactoryEntities.PoolEntryEntity> findByPoolCode(String poolCode);
}

interface ClaimJpaRepository extends JpaRepository<DataFactoryEntities.ClaimEntity, String> {

    List<DataFactoryEntities.ClaimEntity> findByPoolCode(String poolCode);
}

interface DataRowJpaRepository extends JpaRepository<DataFactoryEntities.DataRowEntity, String> {
}

/**
 * QA-46：造数域 JPA 适配器（Q1 模式扩展；四聚合）。
 * 启用开关：hermitix.persistence.datafactory=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.datafactory", havingValue = "jpa")
public class DataFactoryJpaAdapter implements DataFactoryService.Repository {

    private final DslScriptJpaRepository scripts;
    private final PoolEntryJpaRepository poolEntries;
    private final ClaimJpaRepository claims;
    private final DataRowJpaRepository dataRows;

    public DataFactoryJpaAdapter(DslScriptJpaRepository scripts,
            PoolEntryJpaRepository poolEntries, ClaimJpaRepository claims,
            DataRowJpaRepository dataRows) {
        this.scripts = scripts;
        this.poolEntries = poolEntries;
        this.claims = claims;
        this.dataRows = dataRows;
    }

    @Override
    public Optional<DataFactoryService.DslScript> findScript(String code) {
        return scripts.findById(code).map(e -> new DataFactoryService.DslScript(
                e.code, e.name, e.dsl, e.author, e.at));
    }

    @Override
    public void putScript(DataFactoryService.DslScript script) {
        DataFactoryEntities.DslScriptEntity e = new DataFactoryEntities.DslScriptEntity();
        e.code = script.code();
        e.name = script.name();
        e.dsl = script.dsl();
        e.author = script.author();
        e.at = script.at();
        scripts.save(e);
    }

    @Override
    public List<DataFactoryService.PoolEntry> pool(String poolCode) {
        return poolEntries.findByPoolCode(poolCode).stream()
                .map(e -> new DataFactoryService.PoolEntry(e.poolCode, e.key, e.value))
                .toList();
    }

    @Override
    public void putEntry(DataFactoryService.PoolEntry entry) {
        DataFactoryEntities.PoolEntryEntity e = new DataFactoryEntities.PoolEntryEntity();
        e.entryId = entry.poolCode() + "|" + entry.key();
        e.poolCode = entry.poolCode();
        e.key = entry.key();
        e.value = entry.value();
        poolEntries.save(e);
    }

    @Override
    public List<DataFactoryService.Claim> claims(String poolCode) {
        return claims.findByPoolCode(poolCode).stream()
                .map(e -> new DataFactoryService.Claim(e.id, e.poolCode, e.key,
                        e.claimant, e.claimedAt, e.released))
                .toList();
    }

    @Override
    public Optional<DataFactoryService.Claim> findClaim(String claimId) {
        return claims.findById(claimId).map(e -> new DataFactoryService.Claim(
                e.id, e.poolCode, e.key, e.claimant, e.claimedAt, e.released));
    }

    @Override
    public void putClaim(DataFactoryService.Claim claim) {
        DataFactoryEntities.ClaimEntity e = new DataFactoryEntities.ClaimEntity();
        e.id = claim.id();
        e.poolCode = claim.poolCode();
        e.key = claim.key();
        e.claimant = claim.claimant();
        e.claimedAt = claim.claimedAt();
        e.released = claim.released();
        claims.save(e);
    }

    @Override
    public List<DataFactoryService.DataRow> dataRows() {
        return dataRows.findAll().stream()
                .map(e -> new DataFactoryService.DataRow(e.id, e.scriptCode, e.claimId,
                        e.payload, e.at))
                .toList();
    }

    @Override
    public void putDataRow(DataFactoryService.DataRow row) {
        DataFactoryEntities.DataRowEntity e = new DataFactoryEntities.DataRowEntity();
        e.id = row.id();
        e.scriptCode = row.scriptCode();
        e.claimId = row.claimId();
        e.payload = row.payload();
        e.at = row.at();
        dataRows.save(e);
    }
}
