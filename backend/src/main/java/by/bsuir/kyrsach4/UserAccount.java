package by.bsuir.kyrsach4;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "users")
class UserAccount {
    @Id
    UUID id;
    String email;
    @Column(name = "password_hash")
    String passwordHash;
    @Column(name = "display_name")
    String displayName;
    @Column(name = "created_at")
    Instant createdAt;

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_code"))
    Set<ApplicationRole> roles = new LinkedHashSet<>();

    protected UserAccount() {}

    UserAccount(String email, String passwordHash, String displayName, Instant createdAt, ApplicationRole role) {
        this.id = UUID.randomUUID();
        this.email = email;
        this.passwordHash = passwordHash;
        this.displayName = displayName;
        this.createdAt = createdAt;
        this.roles.add(role);
    }
}
