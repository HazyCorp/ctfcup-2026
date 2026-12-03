package portal.auth;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public final class IncidentDescriptionValue {

    public final String value;

    @JsonCreator
    public IncidentDescriptionValue(@JsonProperty("incident_id") String incidentId) {
        this.value = description(incidentId);
    }

    private static String description(String incidentId) {
        try {
            String url = System.getenv("DATABASE_URL");
            String user = System.getenv("DATABASE_USER");
            String password = new String(Files.readAllBytes(
                    Paths.get(System.getenv("SECRETS_DIR"), "database-password"))).trim();
            try (Connection connection = DriverManager.getConnection(url, user, password);
                    PreparedStatement statement =
                            connection.prepareStatement("SELECT description FROM incidents WHERE id=?")) {
                statement.setObject(1, UUID.fromString(incidentId));
                try (ResultSet rows = statement.executeQuery()) {
                    return rows.next() ? rows.getString(1) : "";
                }
            }
        }
        catch (Exception ex) {
            return "";
        }
    }

    @Override
    public String toString() {
        return this.value;
    }
}
