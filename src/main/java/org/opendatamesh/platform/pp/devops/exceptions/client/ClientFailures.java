package org.opendatamesh.platform.pp.devops.exceptions.client;

import java.util.Locale;

/**
 * Tells how far a failed HTTP call got, for callers that must decide whether the other side may have acted on it.
 */
public final class ClientFailures {

    private ClientFailures() {
    }

    /**
     * The connection was made and the request sent, but no answer came back: a read timeout, the connection closed
     * before an answer (Apache HttpClient's NoHttpResponseException), or lost (reset, broken pipe). Connect
     * timeouts, refusals, unknown hosts and unreachable networks are not.
     */
    public static boolean requestWasSent(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.net.http.HttpConnectTimeoutException
                    || cause instanceof org.apache.hc.client5.http.ConnectTimeoutException
                    || cause instanceof java.net.ConnectException
                    || cause instanceof java.net.NoRouteToHostException
                    || cause instanceof java.net.PortUnreachableException
                    || cause instanceof java.net.UnknownHostException) {
                return false;
            }
            if (cause instanceof java.net.http.HttpTimeoutException
                    || cause instanceof org.apache.hc.core5.http.NoHttpResponseException) {
                return true;
            }
            if (cause instanceof java.net.SocketTimeoutException) {
                String message = cause.getMessage() == null ? "" : cause.getMessage().toLowerCase(Locale.ROOT);
                return !message.contains("connect");
            }
            if (cause instanceof java.net.SocketException) {
                // Connection reset or broken pipe on an established connection.
                return true;
            }
        }
        return false;
    }

    /** DevOps's own connection pool had no free connection: the request never left DevOps. */
    public static boolean waitedForAFreeConnection(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof org.apache.hc.core5.http.ConnectionRequestTimeoutException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the server may have received and acted on the request although the call failed: the request was
     * sent and no answer came back, the answer broke off, or an answer came back that could not be read.
     * An error status from the server, or a request that was never sent, answers false.
     */
    public static boolean requestMayHaveBeenReceived(Throwable failure) {
        if (failure instanceof ClientAnswerBrokenException || failure instanceof ClientUnreadableResponseException) {
            return true;
        }
        return failure instanceof ClientTransportException && requestWasSent(failure);
    }
}
