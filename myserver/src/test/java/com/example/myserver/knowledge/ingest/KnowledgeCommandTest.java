package com.example.myserver.knowledge.ingest;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class KnowledgeCommandTest {
    @Test void helpNeedsNoKeyDatasourceOrApplicationContext() {
        assertThatCode(() -> KnowledgeCommand.execute(new String[]{"help"}, Map.of())).doesNotThrowAnyException();
    }

    @Test void unknownCommandsAndExtraArgumentsFailBeforeAnyInfrastructure() {
        assertThatThrownBy(() -> KnowledgeCommand.execute(new String[]{"download"}, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KnowledgeCommand.execute(new String[]{"init-schema", "extra"}, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void schemaCommandRequiresAnExplicitPostgresqlConnection() {
        assertThatThrownBy(() -> KnowledgeCommand.execute(new String[]{"init-schema"}, Map.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("KNOWLEDGE_DB_URL");
        assertThatThrownBy(() -> KnowledgeCommand.execute(new String[]{"init-schema"},
                Map.of("KNOWLEDGE_DB_URL", "jdbc:mysql://localhost/existing_user_database")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("PostgreSQL");
    }

    @Test void unapprovedSourceCannotBeInspectedOrIngestedThroughCli() {
        assertThatThrownBy(() -> KnowledgeCommand.execute(new String[]{"inspect", "KR_KDRI"}, Map.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("approved");
    }

    @Test void jdbcUrlCannotCarryCredentialsOrLeakTheirValues() {
        assertThatThrownBy(() -> KnowledgeCommand.execute(new String[]{"init-schema"},
                Map.of("KNOWLEDGE_DB_URL", "jdbc:postgresql://localhost/knowledge?password=fixture-secret")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("fixture-secret");
    }
}
