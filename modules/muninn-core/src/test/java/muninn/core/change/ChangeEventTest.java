package muninn.core.change;

import muninn.core.Fixtures;
import muninn.core.change.ChangeEvent.Begin;
import muninn.core.change.ChangeEvent.Commit;
import muninn.core.change.ChangeEvent.Delete;
import muninn.core.change.ChangeEvent.Insert;
import muninn.core.change.ChangeEvent.Truncate;
import muninn.core.change.ChangeEvent.Update;
import muninn.core.lsn.Lsn;
import muninn.core.value.ColumnValue;
import muninn.core.value.PgType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChangeEventTest {

    @Test
    void imagemDeChaveSoExpoeColunasDaChave() {
        var key = new OldImage.Key(Fixtures.orderKey(7L));

        assertThat(key.get("id")).isEqualTo(ColumnValue.text("7", PgType.INT8.oid()));
        assertThatThrownBy(() -> key.get("status"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("não foi enviada");
    }

    @Test
    void deleteSempreTemImagemAntiga() {
        assertThatThrownBy(() -> new Delete(OldImage.NONE))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(new Delete(new OldImage.Key(Fixtures.orderKey(7L))).relation().name())
                .isEqualTo("orders");
    }

    @Test
    void insertNaoAceitaToastNaoAlterado() {
        var row = Fixtures.order(7L, "PAID");
        var values = new java.util.ArrayList<>(row.values());
        values.set(2, ColumnValue.UNCHANGED_TOAST);

        assertThatThrownBy(() -> new Insert(new Row(row.relation(), values)))
                .hasMessageContaining("TOAST");
    }

    @Test
    void updateAceitaToastNaoAlteradoNaImagemNova() {
        var row = Fixtures.order(7L, "PAID");
        var values = new java.util.ArrayList<>(row.values());
        values.set(2, ColumnValue.UNCHANGED_TOAST);

        var update = new Update(OldImage.NONE, new Row(row.relation(), values));

        assertThat(update.newRow().hasUnchangedToast()).isTrue();
    }

    @Test
    void beginValidaXidComo32BitsSemSinal() {
        assertThat(new Begin(Lsn.parse("0/199C1B0"), Instant.EPOCH, 4_294_967_295L).xid())
                .isEqualTo(4_294_967_295L);
        assertThatThrownBy(() -> new Begin(Lsn.parse("0/1"), Instant.EPOCH, 4_294_967_296L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void switchSobreOEventoEExaustivo() {
        List<ChangeEvent> events = List.of(
                new Begin(Lsn.parse("0/10"), Instant.EPOCH, 766L),
                new Insert(Fixtures.order(1L, "CREATED")),
                new Update(OldImage.NONE, Fixtures.order(1L, "PAID")),
                new Delete(new OldImage.Key(Fixtures.orderKey(1L))),
                new Truncate(List.of(Fixtures.orders()), false, false),
                new Commit(Lsn.parse("0/10"), Lsn.parse("0/20"), Instant.EPOCH));

        // Sem default: um evento novo na hierarquia quebra esta compilação.
        List<String> labels = events.stream().map(event -> switch (event) {
            case Begin b -> "B" + b.xid();
            case Insert _ -> "I";
            case Update _ -> "U";
            case Delete _ -> "D";
            case Truncate t -> "T" + t.relations().size();
            case Commit _ -> "C";
        }).toList();

        assertThat(labels).containsExactly("B766", "I", "U", "D", "T1", "C");
    }
}