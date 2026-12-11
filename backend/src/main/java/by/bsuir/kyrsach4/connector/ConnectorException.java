package by.bsuir.kyrsach4.connector;

public final class ConnectorException extends RuntimeException {
    private final int status;

    public ConnectorException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
