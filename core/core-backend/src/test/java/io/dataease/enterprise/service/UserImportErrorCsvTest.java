package io.dataease.enterprise.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UserImportErrorCsvTest {
    @Test void spreadsheetFormulaPrefixesAreEscaped(){
        assertEquals("\"'=1+1\"",UserImportService.csv("=1+1"));
        assertEquals("\"'  @SUM(1)\"",UserImportService.csv("  @SUM(1)"));
        assertEquals("\"普通错误\"",UserImportService.csv("普通错误"));
    }
}
