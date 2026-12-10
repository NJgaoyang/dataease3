package io.dataease.datasource.provider;

import io.dataease.enterprise.security.JdbcQueryCancellation;
import org.junit.jupiter.api.Test;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JdbcResultReadTest {
    private final CalciteProvider provider = new CalciteProvider();

    private ResultSet rows(int... types) throws SQLException {
        var rows = mock(ResultSet.class);
        var metadata = mock(ResultSetMetaData.class);
        when(rows.getMetaData()).thenReturn(metadata);
        when(metadata.getColumnCount()).thenReturn(types.length);
        for (int i = 0; i < types.length; i++) {
            when(metadata.getColumnType(i + 1)).thenReturn(types[i]);
            when(metadata.getColumnTypeName(i + 1)).thenReturn("VARCHAR");
        }
        return rows;
    }

    @Test void datesTimestampsAndTextAreReadOncePerCellWithNullsPreserved() throws Exception {
        var rows = rows(Types.DATE, Types.TIMESTAMP, Types.VARCHAR);
        when(rows.next()).thenReturn(true, true, false);
        when(rows.getDate(1)).thenReturn(Date.valueOf("2026-12-08"), (Date) null);
        when(rows.getTimestamp(2)).thenReturn(Timestamp.valueOf("2026-12-08 12:34:56"), (Timestamp) null);
        when(rows.getString(3)).thenReturn("订单", (String) null);
        var result = provider.getData(rows, null, () -> {});
        assertArrayEquals(new String[]{"2026-12-08", "2026-12-08 12:34:56.0", "订单"}, result.get(0));
        assertArrayEquals(new String[]{null, null, null}, result.get(1));
        verify(rows, times(2)).getDate(1);
        verify(rows, times(2)).getTimestamp(2);
        verify(rows, times(2)).getString(3);
    }

    @Test void cancelledBufferedResultStopsBeforeReadingAnotherRow() throws Exception {
        var rows = rows(Types.VARCHAR);
        when(rows.next()).thenReturn(true, true, true, false);
        when(rows.getString(1)).thenReturn("first");
        var registration = mock(JdbcQueryCancellation.Registration.class);
        doNothing().doNothing().doThrow(new SQLException("cancelled", "57014"))
                .when(registration).checkCancelled();

        var failure = assertThrows(SQLException.class, () -> provider.getData(rows, null, registration));
        assertEquals("57014", failure.getSQLState());
        verify(rows, times(2)).next();
        verify(rows, times(1)).getString(1);
    }
}
