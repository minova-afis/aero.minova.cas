package aero.minova.cas.ldap;

import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.ldap.userdetails.LdapUserDetails;

/**
 * Die {@link LdapUserDetails} eines per LDAP angemeldeten Benutzers, ergänzt um ausgewählte Attribute aus dem Active Directory (siehe Property
 * {@code security.ldap.user.attributes}). Die Attribute stehen als Platzhalter in {@code xtcasUserGroup.SecurityToken} (z.B. {@code $extensionAttribute1})
 * und im SQL-Session-Context der Prozeduren zur Verfügung.
 */
public class CasLdapUserDetails implements LdapUserDetails {

	private static final long serialVersionUID = 1L;

	private final LdapUserDetails delegate;

	/** Attributnamen in Kleinbuchstaben, da LDAP-Attributnamen nicht zwischen Groß- und Kleinschreibung unterscheiden. */
	private final Map<String, String> attributes;

	public CasLdapUserDetails(LdapUserDetails delegate, Map<String, String> attributes) {
		this.delegate = delegate;
		this.attributes = new HashMap<>();
		attributes.forEach((name, value) -> this.attributes.put(name.toLowerCase(Locale.ROOT), value));
	}

	/**
	 * @param name
	 *            Name des LDAP-Attributs, Groß-/Kleinschreibung egal.
	 * @return Der Wert des Attributs oder <code>null</code>, wenn er für den Benutzer nicht gesetzt oder nicht konfiguriert ist.
	 */
	public String getAttribute(String name) {
		return name == null ? null : attributes.get(name.toLowerCase(Locale.ROOT));
	}

	@Override
	public String getDn() {
		return delegate.getDn();
	}

	@Override
	public Collection<? extends GrantedAuthority> getAuthorities() {
		return delegate.getAuthorities();
	}

	@Override
	public String getPassword() {
		return delegate.getPassword();
	}

	@Override
	public String getUsername() {
		return delegate.getUsername();
	}

	@Override
	public boolean isAccountNonExpired() {
		return delegate.isAccountNonExpired();
	}

	@Override
	public boolean isAccountNonLocked() {
		return delegate.isAccountNonLocked();
	}

	@Override
	public boolean isCredentialsNonExpired() {
		return delegate.isCredentialsNonExpired();
	}

	@Override
	public boolean isEnabled() {
		return delegate.isEnabled();
	}

	@Override
	public void eraseCredentials() {
		delegate.eraseCredentials();
	}

	@Override
	public boolean equals(Object obj) {
		return obj instanceof CasLdapUserDetails other && delegate.equals(other.delegate) && attributes.equals(other.attributes);
	}

	@Override
	public int hashCode() {
		return delegate.hashCode();
	}

	@Override
	public String toString() {
		return delegate.toString();
	}
}
