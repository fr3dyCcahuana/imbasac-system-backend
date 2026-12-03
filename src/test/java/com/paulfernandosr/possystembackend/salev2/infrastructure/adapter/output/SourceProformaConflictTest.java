package com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.output;

import com.paulfernandosr.possystembackend.salev2.domain.exception.InvalidSaleV2Exception;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.sql.SQLException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SourceProformaConflictTest {
    @Test void translatesOnlyTheProformaUniqueConstraintIntoACorrectableBusinessError() {
        var jdbc=mock(JdbcClient.class);var statement=mock(JdbcClient.StatementSpec.class,RETURNS_SELF);
        when(jdbc.sql(anyString())).thenReturn(statement);
        var conflict=new DuplicateKeyException("SQL internal details",new SQLException("duplicate key ux_sale_source_proforma_id","23505"));
        when(statement.update()).thenThrow(conflict);
        var repository=new PostgresSaleV2Repository(jdbc);
        assertThatThrownBy(()->repository.updateSourceProformaId(8000L,3157L))
            .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("nueva proforma")
            .hasMessageNotContaining("SQL").hasMessageNotContaining("ux_sale");
        var unrelated=new DuplicateKeyException("another index");doThrow(unrelated).when(statement).update();
        assertThatThrownBy(()->repository.updateSourceProformaId(8000L,3157L)).isSameAs(unrelated);
    }
}
