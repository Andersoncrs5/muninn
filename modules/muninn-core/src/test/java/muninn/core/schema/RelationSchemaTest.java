package muninn.core.schema;

import muninn.core.Fixtures;
import muninn.core.change.Row;
import muninn.core.value.ColumnValue;
import muninn.core.value.PgType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RelationSchemaTest {

    @Test
    void resolveColunasPeloNome() {
        var orders = Fixtures.orders();

        assertThat(orders.qualifiedName()).isEqualTo("shop.orders");
        assertThat(orders.indexOf("status")).isEqualTo(2);
        assertThat(orders.keyColumns()).extracting(ColumnDef::name).containsExactly("id");
    }

    @Test
    void colunaInexistenteFalhaComONomeDaTabela() {
        assertThatThrownBy(() -> Fixtures.orders().indexOf("total"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("shop.orders")
                .hasMessageContaining("total");
    }

    @Test
    void rejeitaColunasDuplicadas() {
        var id = new ColumnDef("id", PgType.INT8.oid(), -1, true);

        assertThatThrownBy(() -> new RelationSchema(1L, "shop", "x", ReplicaIdentity.DEFAULT, List.of(id, id)))
                .hasMessageContaining("Coluna duplicada");
    }

    @Test
    void replicaIdentityPeloCodigoDoCatalogo() {
        assertThat(ReplicaIdentity.fromCode('f')).isEqualTo(ReplicaIdentity.FULL);
        assertThatThrownBy(() -> ReplicaIdentity.fromCode('z')).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rowExigeUmValorPorColuna() {
        assertThatThrownBy(() -> new Row(Fixtures.orders(), List.of(ColumnValue.NULL)))
                .hasMessageContaining("1 valores")
                .hasMessageContaining("4 colunas");
    }

    @Test
    void rowLePeloNome() {
        assertThat(Fixtures.order(7L, "PAID").get("status"))
                .isEqualTo(ColumnValue.text("PAID", PgType.TEXT.oid()));
    }
}