package com.opspilot.identity.user.entity;

import com.opspilot.identity.common.entity.PersistentEntity;

import java.util.Locale;
import jakarta.persistence.*;

@Entity
@Table(name = "users")
public class User extends PersistentEntity {
    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "email", nullable = false, length = 255)
    private String email;

    @Column(name = "email_verified", nullable = false)
    private boolean emailVerified;

    @Column(name = "image", nullable = true, columnDefinition = "text")
    private String image;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    public User() {}

    public static String normalizeEmail(String email) {
        return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }

    @PrePersist
    @PreUpdate
    private void normalizeEmailBeforeWrite() {
        email = normalizeEmail(email);
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = normalizeEmail(email); }
    public boolean isEmailVerified() { return emailVerified; }
    public void setEmailVerified(boolean emailVerified) { this.emailVerified = emailVerified; }
    public String getImage() { return image; }
    public void setImage(String image) { this.image = image; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
