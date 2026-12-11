package by.bsuir.kyrsach4;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "roles")
class ApplicationRole {
    @Id
    String code;

    protected ApplicationRole() {}

    String code() {
        return code;
    }
}
