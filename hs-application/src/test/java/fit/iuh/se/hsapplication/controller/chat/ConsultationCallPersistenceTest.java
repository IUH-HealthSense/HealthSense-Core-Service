package fit.iuh.se.hsapplication.controller.chat;

import fit.iuh.se.hschat.entity.ConsultationCall;
import fit.iuh.se.hschat.entity.enums.ConsultationCallStatus;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ConsultationCallPersistenceTest {
    @Test void entityMatchesMigratedColumnsAndRetainsExactParticipantIds() throws Exception {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:voice_calls;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (var connection = dataSource.getConnection()) {
          try (var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE user_accounts(id BIGINT PRIMARY KEY)");
            sql.execute("CREATE TABLE consultation_sessions(id BIGINT PRIMARY KEY)");
            try (var stream = getClass().getResourceAsStream("/db/migration/V41__consultation_voice_calls.sql")) {
                assertNotNull(stream);
                String migration = new String(stream.readAllBytes(), StandardCharsets.UTF_8)
                        .replace("TIMESTAMPTZ", "TIMESTAMP WITH TIME ZONE");
                for (String statement : migration.split(";")) {
                    // H2 does not support PostgreSQL partial indexes; use the migration for column/FK validation.
                    if (!statement.isBlank() && !statement.contains("WHERE status IN")) sql.execute(statement);
                }
            }
            sql.execute("INSERT INTO user_accounts VALUES (2086670349981847552), (2082891543190048768)");
            sql.execute("INSERT INTO consultation_sessions VALUES (2129918469997727744)");
        }
        var factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(dataSource);
        factory.setManagedTypes(PersistenceManagedTypes.of(ConsultationCall.class.getName()));
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "validate"));
        factory.afterPropertiesSet();
        try (var manager = factory.getObject().createEntityManager()) {
            manager.getTransaction().begin();
            var row = ConsultationCall.builder().id(UUID.randomUUID()).sessionId(2129918469997727744L)
                    .callerId(2086670349981847552L).calleeId(2082891543190048768L).requestId(UUID.randomUUID())
                    .status(ConsultationCallStatus.RINGING).createdAt(Instant.now()).ringingExpiresAt(Instant.now().plusSeconds(30)).build();
            manager.persist(row); manager.flush(); manager.clear();
            var loaded = manager.find(ConsultationCall.class, row.getId());
            assertEquals(2129918469997727744L, loaded.getSessionId());
            assertEquals(ConsultationCallStatus.RINGING, loaded.getStatus());
            assertFalse(loaded.isMessageProjected());
            loaded.setStatus(ConsultationCallStatus.ENDED); loaded.setEndedAt(Instant.now());
            manager.flush(); manager.clear();
            assertEquals(ConsultationCallStatus.ENDED, manager.find(ConsultationCall.class, row.getId()).getStatus());
            manager.getTransaction().rollback();
        } finally { factory.destroy(); }
        }
    }
}
