package org.opendatamesh.platform.pp.devops.exceptions.client;

import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

class ClientFailuresTest {

    @Test
    void whenReadTimesOutAfterSendingThenTheRequestMayHaveBeenReceived() {
        ClientTransportException timeout = new ClientTransportException("timeout", new SocketTimeoutException("Read timed out"));

        assertThat(ClientFailures.requestMayHaveBeenReceived(timeout)).isTrue();
    }

    @Test
    void whenConnectionIsRefusedThenTheRequestWasNotReceived() {
        ClientTransportException refused = new ClientTransportException("refused", new ConnectException("Connection refused"));

        assertThat(ClientFailures.requestMayHaveBeenReceived(refused)).isFalse();
    }

    @Test
    void whenTheServerAnswersAnErrorThenTheRequestWasNotTakenUp() {
        assertThat(ClientFailures.requestMayHaveBeenReceived(new ClientException(500, "boom"))).isFalse();
    }
}
