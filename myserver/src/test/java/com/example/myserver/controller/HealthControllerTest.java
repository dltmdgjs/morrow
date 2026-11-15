package com.example.myserver.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HealthControllerTest {
    private final ApplicationAvailability availability = mock(ApplicationAvailability.class);
    private final DataSource dataSource = mock(DataSource.class);
    private final Connection connection = mock(Connection.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws SQLException {
        mvc = MockMvcBuilders.standaloneSetup(new HealthController(availability, dataSource)).build();
        when(availability.getReadinessState()).thenReturn(ReadinessState.ACCEPTING_TRAFFIC);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.isValid(2)).thenReturn(true);
    }

    @Test
    void readyApplicationWithValidDatabaseReturnsOnlyUncacheableUpStatus() throws Exception {
        mvc.perform(get("/healthz"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json("{\"status\":\"UP\"}", true));
        verify(connection).isValid(2);
        verify(connection).close();
    }

    @Test
    void applicationThatRefusesTrafficDoesNotAcquireADatabaseConnection() throws Exception {
        when(availability.getReadinessState()).thenReturn(ReadinessState.REFUSING_TRAFFIC);
        expectDown();
        verifyNoInteractions(dataSource);
    }

    @Test
    void unknownReadinessStateFailsClosedWithoutDatabaseWork() throws Exception {
        when(availability.getReadinessState()).thenReturn(null);
        expectDown();
        verifyNoInteractions(dataSource);
    }

    @Test
    void invalidDatabaseConnectionReturnsOnlyDownAndClosesConnection() throws Exception {
        when(connection.isValid(2)).thenReturn(false);
        expectDown();
        verify(connection).close();
    }

    @Test
    void databaseAcquisitionFailureDoesNotRevealItsDetails() throws Exception {
        when(dataSource.getConnection()).thenThrow(new SQLException("private-database-host and credentials"));
        expectDown();
    }

    @Test
    void databaseValidationFailureDoesNotRevealItsDetails() throws Exception {
        when(connection.isValid(2)).thenThrow(new SQLException("private database detail"));
        expectDown();
        verify(connection).close();
    }

    @Test
    void unexpectedPoolFailureIsStillAGenericUnavailableResponse() throws Exception {
        when(dataSource.getConnection()).thenThrow(new IllegalStateException("private pool detail"));
        expectDown();
    }

    private void expectDown() throws Exception {
        mvc.perform(get("/healthz"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json("{\"status\":\"DOWN\"}", true));
    }
}
