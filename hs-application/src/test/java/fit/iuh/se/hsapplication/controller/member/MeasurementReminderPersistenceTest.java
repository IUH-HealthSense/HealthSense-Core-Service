package fit.iuh.se.hsapplication.controller.member;

import fit.iuh.se.hsnotification.reminder.*;
import fit.iuh.se.hsnotification.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.data.domain.PageRequest;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MeasurementReminderPersistenceTest {
    @Test void migratedEntitiesAndDueQueriesRetainExactAccountIds() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:reminders;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (var connection = ds.getConnection()) {
            try (var sql = connection.createStatement()) {
                sql.execute("CREATE TABLE user_accounts(id BIGINT PRIMARY KEY)");
                sql.execute("INSERT INTO user_accounts VALUES (2086670349981847552)");
                try (var stream = getClass().getResourceAsStream("/db/migration/V42__measurement_reminders.sql")) {
                    assertNotNull(stream);
                    String migration = new String(stream.readAllBytes(), StandardCharsets.UTF_8)
                            .replace("TIMESTAMPTZ", "TIMESTAMP WITH TIME ZONE");
                    for (String statement : migration.split(";")) {
                        if (!statement.isBlank() && !(statement.contains("CREATE INDEX") && statement.contains(" WHERE ")))
                            sql.execute(statement);
                    }
                }
                try (var stream = getClass().getResourceAsStream("/db/migration/V44__remove_reminder_web_push.sql")) {
                    assertNotNull(stream);
                    for (String statement : new String(stream.readAllBytes(), StandardCharsets.UTF_8).split(";"))
                        if (!statement.isBlank()) sql.execute(statement);
                }
                try (var result = sql.executeQuery("SELECT COUNT(*) FROM information_schema.tables WHERE table_name IN ('WEB_PUSH_SUBSCRIPTIONS','REMINDER_PUSH_DELIVERIES')")) {
                    result.next();assertEquals(0,result.getInt(1));
                }
            }
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(ds);
            factory.setManagedTypes(PersistenceManagedTypes.of(MeasurementReminder.class.getName(),
                    ReminderOccurrence.class.getName()));
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "validate"));
            factory.afterPropertiesSet();
            try (var em = factory.getObject().createEntityManager()) {
                var repositories = new JpaRepositoryFactory(em);
                var reminders = repositories.getRepository(MeasurementReminderRepository.class);
                var occurrences = repositories.getRepository(ReminderOccurrenceRepository.class);
                Instant now = Instant.now(); Long user = 2086670349981847552L;
                var r = MeasurementReminder.builder().id(UUID.randomUUID()).userId(user).title("Morning").localTime(LocalTime.NOON)
                        .timezone(MeasurementReminderService.TIMEZONE).weekdays(127).enabled(true).nextRunAt(now.minusSeconds(60))
                        .createdAt(now).updatedAt(now).build();
                var o = ReminderOccurrence.builder().id(UUID.randomUUID()).userId(user).reminderId(r.getId()).title(r.getTitle())
                        .scheduledAt(now.minusSeconds(60)).status("UNREAD").build();
                em.getTransaction().begin();
                em.persist(r); em.persist(o); em.flush(); em.clear();
                var page = PageRequest.of(0,20);
                assertEquals(List.of(r.getId()), reminders.findDue(now,page));
                assertEquals(o.getId(), occurrences.findForMobileSync(user,now.minusSeconds(7*86400L),page).getFirst().getId());
                assertTrue(occurrences.findForMobileSync(999L,now.minusSeconds(7*86400L),page).isEmpty());
                assertEquals(user, reminders.findById(r.getId()).orElseThrow().getUserId());
                em.find(ReminderOccurrence.class,o.getId()).setStatus("SNOOZED");
                em.find(ReminderOccurrence.class,o.getId()).setSnoozeUntil(now.minusSeconds(1));
                em.flush();
                assertEquals(List.of(o.getId()), occurrences.findDueSnoozes(now,page));
                assertEquals("SNOOZED",occurrences.findForMobileSync(user,now.minusSeconds(7*86400L),page).getFirst().getStatus());
                em.getTransaction().rollback();
            } finally { factory.destroy(); }
        }
    }
}
