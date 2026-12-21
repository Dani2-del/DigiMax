package com.Streaming.Streaming.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.Streaming.Streaming.model.CompraStreaming;
import com.Streaming.Streaming.model.PlataformaStreaming;

class StreamingExcelReportServiceTest {

    private final StreamingExcelReportService service = new StreamingExcelReportService();

    @Test
    void generaUnaHojaConLasColumnasElegidas() throws Exception {
        CompraStreaming compra = new CompraStreaming();
        compra.setOperacionId("op-123456789");
        compra.setPlataforma(PlataformaStreaming.NETFLIX);
        compra.setPlanNombre("Estándar");
        compra.setMonto(new BigDecimal("29900.00"));
        compra.setDuracionDias(30);
        compra.setEstado(CompraStreaming.STATUS_PAID);
        compra.setFecha(LocalDateTime.of(2026, 12, 19, 10, 30));

        var columnas = StreamingExcelReportService.ReportColumn.fromKeys(
                List.of("plataforma", "plan", "cobro", "monto", "estado", "fecha"));
        ByteArrayOutputStream salida = new ByteArrayOutputStream();
        service.writeReport(List.of(compra).iterator(), columnas, salida);

        try (XSSFWorkbook libro = new XSSFWorkbook(new ByteArrayInputStream(salida.toByteArray()))) {
            Sheet hoja = libro.getSheet("Compras");
            assertThat(hoja.getRow(0).getCell(0).getStringCellValue()).isEqualTo("Plataforma");
            assertThat(hoja.getRow(1).getCell(0).getStringCellValue()).isEqualTo("Netflix");
            assertThat(hoja.getRow(1).getCell(2).getStringCellValue()).isEqualTo("Mensual");
            assertThat(hoja.getRow(1).getCell(3).getNumericCellValue()).isEqualTo(29900.0);
            assertThat(hoja.getRow(1).getCell(4).getStringCellValue()).isEqualTo("Pagada");
            assertThat(hoja.getRow(1).getCell(5).getStringCellValue()).isEqualTo("19/12/2026 10:30");
        }
    }

    @Test
    void exigeAlMenosUnaColumna() {
        assertThatThrownBy(() -> service.writeReport(List.<CompraStreaming>of().iterator(), List.of(),
                new ByteArrayOutputStream())).isInstanceOf(IllegalArgumentException.class);
        assertThat(StreamingExcelReportService.ReportColumn.fromKeys(List.of("no-existe"))).isEmpty();
    }
}
