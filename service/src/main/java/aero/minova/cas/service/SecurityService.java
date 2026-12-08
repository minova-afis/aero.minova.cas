package aero.minova.cas.service;

import static java.util.Arrays.asList;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;

import ch.minova.foundation.rest.auth.grants.persistence.GroupMemberRepository;
import ch.minova.foundation.rest.auth.config.AuthProperties;

import aero.minova.cas.CustomLogger;
import aero.minova.cas.api.domain.Column;
import aero.minova.cas.api.domain.DataType;
import aero.minova.cas.api.domain.ProcedureException;
import aero.minova.cas.api.domain.Row;
import aero.minova.cas.api.domain.Table;
import aero.minova.cas.api.domain.Value;
import aero.minova.cas.sql.SystemDatabase;
import lombok.Setter;
import lombok.val;

@Service
@Setter
public class SecurityService {

	/**
	 * Platzhalter in {@code xtcasUserGroup.SecurityToken}: steht für den Login-Namen des jeweiligen Benutzers. Eine Gruppe mit dem SecurityToken
	 * {@code #G_SIS_User#$user} sorgt dafür, dass jedes Mitglied von {@code G_SIS_User} (also wer den Token {@code G_SIS_User} besitzt) bei aktivierter
	 * RowLevelSecurity die Zeilen mit seinem eigenen Login-Namen als SecurityToken sieht, ohne dass pro Benutzer eine eigene Gruppe angelegt werden muss.
	 * Der Platzhalter wirkt nur zusammen mit mindestens einem weiteren Token der Gruppe, den der Benutzer besitzt (Gruppenmitgliedschaft).
	 */
	public static final String USER_PLACEHOLDER = "$user";

	/**
	 * Allgemein steht ein Token der Form {@code $name} in {@code xtcasUserGroup.SecurityToken} für einen Wert des angemeldeten Benutzers: {@code $user} für den
	 * Login-Namen, jeder andere Name für das gleichnamige AD-Attribut (siehe {@code security.ldap.user.attributes}), z.B. {@code $extensionAttribute1}.
	 */
	public static final String PLACEHOLDER_PREFIX = "$";

	/** Kommagetrennte Liste von AD-Attributen, die beim LDAP-Login gelesen und als Platzhalter verwendbar sind. */
	@org.springframework.beans.factory.annotation.Value("${security.ldap.user.attributes:}")
	private String ldapUserAttributes;

	/** @return <code>true</code>, wenn der Token ein Platzhalter der Form {@code $name} ist. */
	public static boolean isPlaceholder(String token) {
		return token != null && token.length() > 1 && token.startsWith(PLACEHOLDER_PREFIX);
	}

	/** Zerlegt die kommagetrennte Liste der Attributnamen. Leere Einträge und Duplikate (ohne Beachtung der Schreibweise) werden entfernt. */
	public static List<String> parseAttributeNames(String commaSeparated) {
		List<String> names = new ArrayList<>();
		if (commaSeparated == null) {
			return names;
		}
		for (String name : commaSeparated.split(",")) {
			String trimmed = name.trim();
			if (!trimmed.isEmpty() && names.stream().noneMatch(trimmed::equalsIgnoreCase)) {
				names.add(trimmed);
			}
		}
		return names;
	}

	/** @return Die in {@code security.ldap.user.attributes} konfigurierten AD-Attribute. */
	public List<String> getConfiguredUserAttributeNames() {
		return parseAttributeNames(ldapUserAttributes);
	}

	/**
	 * Liefert den Wert eines Benutzer-Attributs für den angemeldeten Benutzer. Bei LDAP-Anmeldung ist das der Wert des AD-Attributs. Fehlt er, oder erfolgt die
	 * Anmeldung nicht per LDAP (z.B. Datenbank-Login für lokale Tests), gilt ersatzweise der {@code UserSecurityToken} aus {@code xtcasUser} (ohne '#').
	 *
	 * @param name
	 *            Name des Attributs, z.B. {@code extensionAttribute1}.
	 * @return Der Wert oder <code>null</code>, wenn es keinen gibt. Dann hat der Benutzer für diesen Platzhalter keinen Token.
	 */
	public String getUserAttribute(String name) {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication == null || name == null) {
			return null;
		}
		if (authentication.getPrincipal() instanceof aero.minova.cas.ldap.CasLdapUserDetails details) {
			String value = details.getAttribute(name);
			if (value != null && !value.isBlank()) {
				return value.trim();
			}
		}
		return loadUserSecurityToken(authentication.getName());
	}

	/**
	 * @param username
	 *            Login-Name.
	 * @return Der {@code UserSecurityToken} des Benutzers aus {@code xtcasUser} ohne '#' oder <code>null</code>, wenn es keinen Eintrag oder keinen Wert gibt.
	 */
	public String loadUserSecurityToken(String username) {
		Table tUser = new Table();
		tUser.setName("xtcasUser");
		tUser.addColumn(new Column("KeyText", DataType.STRING));
		tUser.addColumn(new Column("UserSecurityToken", DataType.STRING));
		tUser.addColumn(new Column("Memberships", DataType.STRING));
		Row userEntry = new Row();
		userEntry.setValues(Arrays.asList(new Value(username, null), new Value("", null), new Value("", null)));
		tUser.addRow(userEntry);

		Table result = unsecurelyGetIndexView(tUser);
		if (result == null || result.getRows() == null || result.getRows().isEmpty()) {
			return null;
		}
		Value token = result.getRows().get(0).getValues().get(1);
		if (token == null || token.getStringValue() == null) {
			return null;
		}
		String value = token.getStringValue().replace("#", "").trim();
		return value.isEmpty() ? null : value;
	}

	ViewService viewService;

	@Autowired
	SystemDatabase systemDatabase;

	@Autowired
	public CustomLogger customLogger;

	@Autowired
	OidcRoleProvisioningService oidcRoleProvisioningService;

	// Only exists as a bean when foundation.rest.auth.grants.enabled=true (GrantsAutoConfiguration is
	// @ConditionalOnProperty-gated) - required = false so login_dataSource=database keeps working exactly as
	// before on any deployment that hasn't opted into Groups+Grants. See loadGrantsGroupTokens().
	@Autowired(required = false)
	GroupMemberRepository groupMemberRepository;

	// Unconditionally registered (foundation.rest.auth's AutoConfiguration itself is unconditional), so this is
	// always safe to inject even when grants are disabled - only actually read inside loadGrantsGroupTokens(),
	// which short-circuits before touching it if groupMemberRepository is null.
	@Autowired
	AuthProperties authProperties;

	@org.springframework.beans.factory.annotation.Value("${login_dataSource:}")
	private String dataSource;

	/**
	 * Prüft, ob die minimal notwendigen Datenbank-Objekte für die Privileg-Prüfung in der Datenbank aufgesetzt wurden. Dazu prüft man, ob die
	 * `xvcasUserSecurity` vorhanden ist.
	 *
	 * @return <code>true</code>, wenn die Privilegien eines Nutzers anhand der Datenbank geprüft werden können.
	 * @throws Exception
	 *             Fehler bei der Ermittelung
	 */
	public boolean arePrivilegeStoresSetup() throws Exception {
		return isTablePresent("xvcasusersecurity");
	}

	public boolean isTablePresent(String tableName) throws Exception {
		try (final Connection connection = systemDatabase.getConnection()) {
			boolean result = connection.getMetaData()//
					.getTables(null, null, tableName, null)//
					.next();
			connection.commit();
			return result;
		}
	}

	/**
	 * Überprüft, ob es in der vCASUserPrivileges mindestens einen Eintrag für die User Group des momentan eingeloggten Users gibt. Die Abfrage sieht
	 * folgendermaßen aus: select PrivilegeKeyText,KeyText,RowLevelSecurity from xvcasUserSecurity where (PrivilegeKeyText = privilegeName and SecurityToken =
	 * UserSecurityToken1) or (PrivilegeKeyText = privilegeName and SecurityToken = UserSecurityToken2) or ... Die erzeugten Rows haben folgendes Format: Row r
	 * = [Tabellenname,UserSecurityToken,RowLevelSecurity], Beispiel: Row r = ["tTestTabelle","User1",1], Row r2 = ["tTestTabelle","User2",0]
	 *
	 * @param privilegeName
	 *            Das Privilege, für das ein Recht eingefordert wird.
	 * @return Enthält alle Gruppen, die ein Recht auf das Privileg haben.
	 **/
	public List<Row> getPrivilegePermissions(String privilegeName) {
		if (privilegeName != null && privilegeName.toLowerCase().startsWith("dbo.")) {
			privilegeName = privilegeName.substring("dbo.".length());
		}
		loadAllPrivileges();
		@SuppressWarnings("unchecked")
		List<GrantedAuthority> allUserAuthorities = (List<GrantedAuthority>) SecurityContextHolder.getContext().getAuthentication().getAuthorities();
		Table userPrivileges = new Table();
		userPrivileges.setName("xvcasUserSecurity");
		List<Column> columns = new ArrayList<>();
		columns.add(new Column("PrivilegeKeyText", DataType.STRING));
		columns.add(new Column("SecurityToken", DataType.STRING));
		columns.add(new Column("RowLevelSecurity", DataType.BOOLEAN));
		columns.add(Column.AND_FIELD);
		userPrivileges.setColumns(columns);

		for (GrantedAuthority ga : allUserAuthorities) {

			// Überprüfen, ob der SecurityToken an irgendeiner Position in der SecurityToken-Spalte auftaucht.
			Row tableNameAndUserToken = new Row();

			// Token ist in der Mitte des Strings.
			tableNameAndUserToken.setValues(
					asList(new Value(privilegeName, null), new Value("%#" + ga.getAuthority() + "#%", null), new Value("", null), new Value(false, null)));
			// Token ist am Ende des Strings
			tableNameAndUserToken
					.setValues(asList(new Value(privilegeName, null), new Value("%#" + ga.getAuthority(), null), new Value("", null), new Value(false, null)));
			userPrivileges.addRow(tableNameAndUserToken);
		}

		// Gruppen mit Platzhaltern ($user und die konfigurierten AD-Attribute): Token steht am Ende oder in der Mitte des Strings.
		// Ob der Benutzer Mitglied der Gruppe ist, wird unten geprüft.
		final String currentUser = SecurityContextHolder.getContext().getAuthentication().getName();
		if (!allUserAuthorities.isEmpty()) {
			List<String> placeholderNames = new ArrayList<>(List.of(USER_PLACEHOLDER.substring(PLACEHOLDER_PREFIX.length())));
			for (String attributeName : getConfiguredUserAttributeNames()) {
				if (placeholderNames.stream().noneMatch(attributeName::equalsIgnoreCase)) {
					placeholderNames.add(attributeName);
				}
			}
			for (String placeholderName : placeholderNames) {
				for (String pattern : List.of("%#" + PLACEHOLDER_PREFIX + placeholderName, "%#" + PLACEHOLDER_PREFIX + placeholderName + "#%")) {
					Row placeholderRow = new Row();
					placeholderRow.setValues(asList(new Value(privilegeName, null), new Value(pattern, null), new Value("", null), new Value(false, null)));
					userPrivileges.addRow(placeholderRow);
				}
			}
		}
		// Aufgelöste Platzhalter, damit pro Anfrage jedes Attribut nur einmal ermittelt wird.
		final java.util.Map<String, String> resolvedPlaceholders = new java.util.HashMap<>();

		// Hier bekommen wir Rows zurück, die in irgendeiner Weise unsere Tokens enthalten.
		List<Row> queryResult = unsecurelyGetIndexView(userPrivileges).getRows();

		// Hier filtern wir noch alle SecurityToken raus, die nicht unserem Benutzer gehören.
		List<Row> returnRows = new ArrayList<>();
		for (Row r : queryResult) {
			List<String> resultAuthorities = Stream.of(r.getValues().get(1).getStringValue().split("#"))//
					.map(String::new)//
					.collect(Collectors.toList());

			// Ein Platzhalter ($user, $extensionAttribute1, ...) gilt nur, wenn der Benutzer Mitglied der Gruppe ist, d.h. mindestens einen weiteren Token
			// der Gruppe besitzt.
			final boolean memberOfPlaceholderGroup = resultAuthorities.stream()//
					.anyMatch(a -> a != null && !a.isBlank() && !isPlaceholder(a) && allUserAuthorities.contains(new SimpleGrantedAuthority(a)));

			for (String authority : resultAuthorities) {
				if (isPlaceholder(authority)) {
					if (memberOfPlaceholderGroup) {
						String value = resolvedPlaceholders.computeIfAbsent(authority.toLowerCase(java.util.Locale.ROOT), key -> {
							String placeholderName = authority.substring(PLACEHOLDER_PREFIX.length());
							String resolved = USER_PLACEHOLDER.equalsIgnoreCase(authority) ? currentUser : getUserAttribute(placeholderName);
							return resolved == null ? "" : resolved;
						});
						if (!value.isBlank()) {
							Row newRow = new Row();
							newRow.setValues(asList(r.getValues().get(0), new Value(value, null), r.getValues().get(2)));
							returnRows.add(newRow);
						}
					}
					continue;
				}
				if (authority != null && !authority.isBlank() && allUserAuthorities.contains(new SimpleGrantedAuthority(authority))) {
					r.getValues().set(1, new Value(authority, null));
					Row newRow = new Row();
					newRow.setValues(asList(r.getValues().get(0), new Value(authority, null), r.getValues().get(2)));
					returnRows.add(newRow);
				}
			}

		}

		return returnRows;
	}

	/**
	 * Lädt für LDAP- und Datenbankbankbenutzer die Rollen der User Groups in den SecurityContext.
	 */
	public void loadAllPrivileges() {
		try {
			Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
			if (authentication != null) {
				List<String> userSecurityTokens = new ArrayList<>();

				// Je nachdem, ob per LDAP oder Database autorisiert wird, wird entweder auf der xtcasUser abgefragt oder auf der xtcasUsers.
				if (dataSource.equalsIgnoreCase("ldap")) {
					userSecurityTokens = loadLDAPUserTokens(authentication.getName());
				} else if (dataSource.equalsIgnoreCase("database")) {
					userSecurityTokens = loadDatabaseUserTokens(authentication.getName());
					// Groups+Grants bridging (aero.minova.cas#1497): tNgGroupMembers membership, merged in as
					// plain authority strings alongside the legacy xtcasAuthorities/xtcasUserGroup tokens above -
					// loadUserGroupPrivileges() below treats every string in userSecurityTokens uniformly, so this
					// needs no changes there. A no-op (empty list) when grants are disabled.
					userSecurityTokens.addAll(loadGrantsGroupTokens(authentication.getName()));
				} else if (dataSource.equalsIgnoreCase("oidc")) {
					// The JWT's roles are authoritative for OIDC users — no xtcasAuthorities/xtcasUser lookup.
					// They're merged into userSecurityTokens below via `authorities` (the JWT-derived
					// GrantedAuthorities already on this Authentication). We only need to make sure a matching
					// xtcasUserGroup row exists for each role before that merge, so it isn't silently a no-op.
					List<String> roleNames = authentication.getAuthorities().stream()
							.map(GrantedAuthority::getAuthority).collect(Collectors.toList());
					oidcRoleProvisioningService.ensureRolesProvisioned(roleNames);
				}

				List<GrantedAuthority> oldAuthorities = (List<GrantedAuthority>) authentication.getAuthorities();

				// Hier werden die SecurityTokens der Gruppen ausgelesen.
				List<GrantedAuthority> grantedAuthorities = loadUserGroupPrivileges(authentication.getName(), userSecurityTokens, oldAuthorities);

				// GrantedAuthorities zu SimpleGrantedAuthorities ummappen, da Typecasting in diesem Fall nicht funktioniert.
				List<SimpleGrantedAuthority> updatedAuthorities = new ArrayList<>();
				for (GrantedAuthority ga : grantedAuthorities) {
					SimpleGrantedAuthority authority = new SimpleGrantedAuthority(ga.getAuthority());
					updatedAuthorities.add(authority);
				}

				// Neue Authentication mit den alten Logindaten erstellen und in den Context setzen. Ein
				// JwtAuthenticationToken (OIDC) muss dabei sein Typ behalten, statt stillschweigend zu einem
				// UsernamePasswordAuthenticationToken degradiert zu werden — sonst würde jeder zukünftige Code, der
				// z.B. per `instanceof JwtAuthenticationToken` oder auf den Jwt-Claims arbeitet, unbemerkt brechen.
				Authentication newAuth;
				if (authentication instanceof JwtAuthenticationToken jwtAuth) {
					newAuth = new JwtAuthenticationToken(jwtAuth.getToken(), updatedAuthorities, jwtAuth.getName());
				} else {
					newAuth = new UsernamePasswordAuthenticationToken(authentication.getPrincipal(), authentication.getCredentials(),
							updatedAuthorities);
				}

				SecurityContextHolder.getContext().setAuthentication(newAuth);
			}
		} catch (Exception e) {
			throw new IllegalArgumentException(e.getMessage(), e);
		}

	}

	/**
	 * Wie {@link #getIndexView(Table)}, nur ohne die erste Sicherheits-Abfrage, um die maximale Länge zu erhalten. Ist nur für die Sicherheitsabfragen gedacht,
	 * um nicht zu viele unnötige SQL-Abfragen zu machen.
	 *
	 * @param inputTable
	 *            Die Parameter, der SQL-Anfrage die ohne Sicherheitsprüfung durchgeführt werden soll.
	 * @return Das Ergebnis der Abfrage.
	 */
	public Table unsecurelyGetIndexView(Table inputTable) {
		return viewService.unsecurelyGetIndexView(inputTable);

	}

	/**
	 * Entfernt alle Spalten der Eingabe-Tabelle, auf die der Nutzer keinen Zugriff hat.
	 * <p>
	 * TODO Idee: Man sollte eine neue Tabelle erstellen, statt die Eingabe abzuändern, da die Methoden-Signature impliziert, dass die InputTable nicht geändert
	 * wird.<br>
	 * Die Sql-Abfrage hat folgendes Format:<br>
	 * <code>
	 * select TableName, ColumnName, SecurityToken from xtcasColumnSecurity where (TableName =
	 * inputTableName and SecurityToken = UserSecurityToken1) or (TableName = inputTableName and SecurityToken = UserSecurityToken2) or ...
	 * </code> <br>
	 * ToDo: kann man nicht schreiben: Select ... from where tableName = inputTableName and SecurityToken in ( token1, token2, ... ) <br>
	 * Die Rows der zurückgelieferten Table haben folgendes Format:<br>
	 * Row r = [Tabellenname,ColumnName,SecurityToken],<br>
	 * Beispiel: Row r = ["tTestTabelle","Spalte1","User1"]<br>
	 * Row r = ["tTestTabelle","Spalte2","User1"]
	 *
	 * @param inputTable
	 *            Enthält den Tabellen-Namen und die Spalten, welche von einem Nutzer angefragt werden.
	 * @param userGroups
	 *            Die Nutzer-Gruppen/Rollen, welche Zugriff auf die Tabelle haben wollen.
	 * @return Diese Tabelle enthält die Spalten, welche für die Index-View von diesem User verwendet werden dürfen.
	 * @author weber
	 */
	public Table columnSecurity(Table inputTable, List<Row> userGroups) {
		Table columnSec = new Table();
		columnSec.setName("xtcasColumnSecurity");
		List<Column> columns = new ArrayList<>();
		columns.add(new Column("TableName", DataType.STRING));
		columns.add(new Column("ColumnName", DataType.STRING));
		columns.add(new Column("SecurityToken", DataType.STRING));
		columnSec.setColumns(columns);

		List<Row> columnRestrictionsForThisUserAndThisTable = new ArrayList<>();
		for (Row row : userGroups) {
			// Hier wird darauf abgefragt, welche UserGruppen für die angeforderte Tabelle autorisiert sind. Hierbei sollte die Schreibweise der Tabelle/View
			// egal sein.
			if (row.getValues().get(0).getStringValue().equalsIgnoreCase(inputTable.getName())) {
				Row bar = new Row();
				bar.setValues(asList(new Value(inputTable.getName(), null), new Value("", null), new Value(row.getValues().get(1).getStringValue(), null)));
				List<Row> checkRow = new ArrayList<>();
				checkRow.add(bar);
				columnSec.setRows(checkRow);
				List<Row> tokenSpecificAuthorities = unsecurelyGetIndexView(columnSec).getRows();
				// wenn es in der tColumnSecurity keinen Eintrag für diese Tabelle gibt, dann darf der User jede Spalte ansehen
				if (tokenSpecificAuthorities.isEmpty())
					return inputTable;
				columnRestrictionsForThisUserAndThisTable.addAll(tokenSpecificAuthorities);
			}
		}
		List<String> grantedColumns = new ArrayList<>();
		// die Spaltennamen, welche wir durch den Select erhalten haben, in eine List packen, dabei darauf achten,
		// dass verschiedene SecurityTokens dieselbe Erlaubnis haben können, deshalb Doppelte rausfiltern
		for (Row row : columnRestrictionsForThisUserAndThisTable) {
			String grantedColumnFromtColumnSecurity = row.getValues().get(1).getStringValue();
			if (!grantedColumns.contains(grantedColumnFromtColumnSecurity)) {
				grantedColumns.add(grantedColumnFromtColumnSecurity);
			}
		}

		// wenn SELECT *, dann ist wantedColumns leer
		List<Column> wantedColumns = new ArrayList<>(inputTable.getColumns());
		if (wantedColumns.isEmpty())
			for (String s : grantedColumns) {
				inputTable.addColumn(new Column(s, DataType.STRING));
			}

		// Hier wird herausgefiltert, welche der angeforderten Spalten(wantedColumns) genehmigt werden können(grantedColumns)
		for (Column column : wantedColumns) {
			if (!grantedColumns.contains(column.getName())) {
				for (Row r : inputTable.getRows()) {
					r.getValues().remove(inputTable.getColumns().indexOf(column));
				}
				inputTable.getColumns().remove(column);
			}
		}

		// falls die Spalten der inputTable danach leer sind, darf wohl keine Spalte gesehen werden
		if (inputTable.getColumns().isEmpty()) {
			RuntimeException exception = new RuntimeException(
					"msg.ColumnSecurityError %" + SecurityContextHolder.getContext().getAuthentication().getName() + " %" + inputTable.getName());
			customLogger.logError("No columns available for this user", exception);
			throw exception;
		}
		return inputTable;
	}

	/**
	 * Fügt an das Ende der Where-Klausel die Abfrage nach den SecurityTokens des momentan eingeloggten Users und dessen Gruppen an Der resultierende String hat
	 * dann folgendes Format: [and/where] ((SecurityToken IS NULL) or (SecurityToken IN (UserSecurityToken1, UserSecurityToken2, ...))
	 *
	 * @param isFirstWhereClause
	 *            Abhängig davon, ob bereits eine where-Klausel besteht oder nicht, muss 'where' oder 'and' vorne angefügt werden
	 * @param requestingAuthorities
	 *            Die Rollen des Nutzers, welche ein Recht auf einen Zugriff haben.
	 * @return einen String, der entweder an das Ende der vorhandenen Where-Klausel angefügt wird oder die Where-Klausel selbst ist
	 */
	public static String rowLevelSecurity(boolean isFirstWhereClause, List<Row> requestingAuthorities) {
		List<String> requestingRoles = new ArrayList<>();
		if (!requestingAuthorities.isEmpty()) {
			requestingRoles = extractUserTokens(requestingAuthorities);
			// falls die Liste leer ist, darf der User alle Spalten sehen
			if (requestingRoles.isEmpty()) {
				return "";
			}
		}

		final StringBuffer rowSec = new StringBuffer();
		// Falls where-Klausel bereits vorhanden 'where' anfügen, wenn nicht, dann 'and'
		if (isFirstWhereClause) {
			rowSec.append("\r\nwhere (");
		} else {
			rowSec.append("\r\nand (");
		}
		// Wenn SecurityToken null, dann darf jeder User die Spalte sehen
		rowSec.append(" ( SecurityToken IS NULL )");

		if (!requestingRoles.isEmpty()) {
			rowSec.append("\r\nor ( SecurityToken IN (");
			for (String r : requestingRoles) {
				rowSec.append("'").append(r.replace('#', ' ').trim().replace("'", "''")).append("',");
			}
			rowSec.deleteCharAt(rowSec.length() - 1);
			rowSec.append(") )");
		}
		rowSec.append(" )");
		return rowSec.toString();
	}

	/**
	 * @param requestingAuthorities
	 *            eine Liste an Rows im Format: eine Row = ("ProzedurName","UserSecurityToken","RowLevelSecurity-Bit").
	 * @return Eine Liste an Strings, welche alle relevanten UserSecurityTokens beinhaltet oder eine leere Liste, falls ein SecurityToken die Berechtigung hat
	 *         alle Rows zu sehen.
	 * @author weber
	 */
	public static List<String> extractUserTokens(List<Row> requestingAuthorities) {
		List<String> requestingRoles = new ArrayList<>();

		for (Row authority : requestingAuthorities) {
			/*
			 * Falls auch nur einmal false in der RowLevelSecurity-Spalte vorkommt, darf der User die komplette Tabelle sehen. Ist dies der Fall, können wir
			 * ruhig eine leere Liste zurückgeben, da deren Inhalt die UserSecurityTokens wären, nach welchen gefiltert werden würde.
			 */
			if (!Boolean.TRUE.equals(authority.getValues().get(2).getBooleanValue())) {
				return new ArrayList<>();
			}
			// Hier sind die Rollen/UserSecurityToken, welche autorisiert sind, auf die Tabelle zuzugreifen.
			String value = authority.getValues().get(1).getStringValue().trim().toLowerCase();
			if (!value.isEmpty() && !requestingRoles.contains(value)) {
				requestingRoles.add(authority.getValues().get(1).getStringValue().toLowerCase());
			}
		}
		return requestingRoles;
	}

	/**
	 * Findet die SecurityToken-Spalte der übergebenen Table.
	 *
	 * @param inputTable
	 *            Die Table, in welcher nach der SecurityToken-Spalte gesucht werden soll.
	 * @return Der int-Wert der Spalte, in welcher der SecurityToken ist.
	 * @throws ProcedureException
	 *             Falls keine SecurityToken-Spalte gefunden werden kann.
	 */
	public int findSecurityTokenColumn(Table inputTable) throws ProcedureException {
		int securityTokenInColumn = -1;
		// Herausfinden an welcher Stelle die Spalte mit den SecurityTokens ist
		for (int i = 0; i < inputTable.getColumns().size(); i++) {
			if (inputTable.getColumns().get(i).getName().equals("SecurityToken")) {
				securityTokenInColumn = i;
			}
		}
		if (securityTokenInColumn < 0) {
			throw new ProcedureException("msg.MissingSecurityTokenColumn");
		}
		return securityTokenInColumn;
	}

	/**
	 * Falls die Row-Level-Security für die Prozedur eingeschaltet ist (Einträge in der Liste vorhanden), sollten die Rows nach dem Ausführen der Prozedur
	 * gefiltert werden. Überprüft, ob der SecurityToken der rowToBeChecked mit mind. 1 SecurityToken des Users übereinstimmt.
	 *
	 * @param userSecurityTokens
	 *            Eine Liste an Strings von UserSecurityTokens.
	 * @param rowToBeChecked
	 *            Die Row aus dem SqlProcedureResult, welche überprüft werden muss.
	 * @param securityTokenInColumn
	 *            Die Spalte als int, in welcher der SecurityToken liegt.
	 * @return True, falls einer der SecurityTokens übereinstimmt (oder die Liste <code>userSecurityTokens</code> leer ist), andernfalls False.
	 */
	public boolean isRowAccessValid(List<String> userSecurityTokens, Row rowToBeChecked, int securityTokenInColumn) {
		if (!userSecurityTokens.isEmpty()) {
			String securityTokenValue = rowToBeChecked.getValues().get(securityTokenInColumn).getStringValue();
			return securityTokenValue == null || userSecurityTokens.contains(securityTokenValue.toLowerCase());
		} else {
			return true;
		}
	}

	/**
	 * Updatet die Rollen, welche momentan im SecurityContext für den eingeloggten User hinterlegt sind, anhand folgender Abfrage:<br>
	 * <code>select
	 * KeyText,UserSecurityToken,Memberships from xtcasUser where KeyText = username
	 * </code>
	 * 
	 * @param username
	 *            Der Username dessen Rollen geladen werden sollen.
	 * @param userSecurityTokens
	 * @param authorities
	 *            Die Liste an GrantedAuthorities, die der User bereits besitzt.
	 * @return Die Liste an bereits vorhandenen GrantedAuthorities vereint mit den neuen Authorities.
	 */
	public List<GrantedAuthority> loadUserGroupPrivileges(String username, List<String> userSecurityTokens, List<GrantedAuthority> authorities) {
		// Füge der Liste der ausgelesenen Authorities aus der Datenbank die Authorities hinzu, welche bereits vorhanden waren.
		if (authorities != null) {
			for (GrantedAuthority ga : authorities) {
				if (!userSecurityTokens.contains(ga.getAuthority())) {
					userSecurityTokens.add(ga.getAuthority());
				}
			}
		}

		// Hier werden die Berechtigungen der Gruppen noch herausgesucht anhand der userSecurityToken-Liste.
		Table groups = new Table();
		groups.setName("xtcasUserGroup");
		List<Column> groupColumns = new ArrayList<>();
		groupColumns.add(new Column("KeyText", DataType.STRING));
		groupColumns.add(new Column("SecurityToken", DataType.STRING));
		groups.setColumns(groupColumns);
		for (String s : userSecurityTokens) {
			if (!s.trim().isEmpty()) {
				Row tokens = new Row();
				tokens.setValues(Arrays.asList(new Value(s.trim(), null), new Value("", "!null")));
				groups.addRow(tokens);
			}
		}
		if (!groups.getRows().isEmpty()) {
			List<Row> groupTokens = unsecurelyGetIndexView(groups).getRows();
			List<String> groupSecurityTokens = new ArrayList<>();
			for (Row r : groupTokens) {
				String memberships = r.getValues().get(1).getStringValue();
				// Die Memberships-Spalte in der xtcasUserGroup ist ein langer String. Hier wird der String beim Zeichen '#' getrennt und dann werden alle
				// SecurityToken einer Gruppe der Liste hinzufügen
				val membershipsAsList = Stream.of(memberships.split("#"))//
						.map(String::trim)//
						.collect(Collectors.toList());
				groupSecurityTokens.addAll(membershipsAsList);
			}

			// Verschiedene Rollen/Gruppen können dieselbe Berechtigung haben, deshalb rausfiltern. Wir wollen keine Einträge doppelt haben.
			for (String string : groupSecurityTokens) {
				if (!isPlaceholder(string) && !userSecurityTokens.contains(string))
					userSecurityTokens.add(string);
			}
		}

		List<GrantedAuthority> grantedAuthorities = new ArrayList<>();
		for (String string : userSecurityTokens) {
			if (!string.isEmpty())
				grantedAuthorities.add(new SimpleGrantedAuthority(string));
		}

		return grantedAuthorities;
	}

	/**
	 * @param username
	 * @return
	 */
	public List<String> loadDatabaseUserTokens(String username) {
		Table dataBaseTable = new Table();
		dataBaseTable.setName("xtcasAuthorities");
		List<Column> columns = new ArrayList<>();
		columns.add(new Column("Username", DataType.STRING));
		columns.add(new Column("Authority", DataType.STRING));
		dataBaseTable.setColumns(columns);
		Row userEntry = new Row();
		userEntry.setValues(Arrays.asList(new Value(username, null), null));
		dataBaseTable.addRow(userEntry);

		// dabei sollte nur eine ROW rauskommen, da jeder User eindeutig sein müsste
		Table membershipsFromUser = unsecurelyGetIndexView(dataBaseTable);
		List<String> userSecurityTokens = new ArrayList<>();

		if (!membershipsFromUser.getRows().isEmpty()) {
			for (Row userGroupRow : membershipsFromUser.getRows()) {
				Value userGroupName = userGroupRow.getValues().get(1);
				if (userGroupName != null && !userGroupName.getStringValue().strip().isBlank()) {
					userSecurityTokens.add(userGroupName.getStringValue().strip());
				}
			}

			// überprüfen, ob der einzigartige userSecurityToken bereits in der Liste der Memberships vorhanden war, wenn nicht, dann hinzufügen
			String uniqueUserToken = membershipsFromUser.getRows().get(0).getValues().get(1).getStringValue().replace("#", "").trim();
			if (!userSecurityTokens.contains(uniqueUserToken))
				userSecurityTokens.add(uniqueUserToken);
		} else {
			// falls der User nicht in der Datenbank gefunden wurde, wird sein Benutzername als einzigartiger userSecurityToken verwendet
			userSecurityTokens.add(username);
		}
		return userSecurityTokens;
	}

	/**
	 * Groups+Grants bridging (aero.minova.cas#1497): {@code tNgGroupMembers} group memberships for
	 * {@code username}, converted into the same {@code rolesPrefix}-prefixed authority-string shape
	 * {@code ch.minova.foundation.rest.auth.grants.check.GrantsChecker} already expects from OIDC role claims
	 * (see {@code GroupNames.extract} there) - so the exact same {@code GrantsChecker.groupsOf(...)} logic
	 * resolves group membership identically regardless of whether the caller authenticated via OIDC or via
	 * {@code login_dataSource=database}, with zero changes needed on the {@code foundation.rest.auth} side.
	 * <p>
	 * Returns an empty list, never {@code null}, when {@code foundation.rest.auth.grants.enabled} is off -
	 * {@link GroupMemberRepository} simply doesn't exist as a bean then, same pattern as
	 * {@code AutoSetupService}'s {@code GrantsDiscoveryService} field.
	 */
	public List<String> loadGrantsGroupTokens(String username) {
		if (groupMemberRepository == null) {
			return List.of();
		}
		String rolesPrefix = authProperties.getOidc().getRolesPrefix();
		return groupMemberRepository.findByUsername(username).stream()
				.map(member -> rolesPrefix + member.getGroup().getKeyText())
				.toList();
	}

	/**
	 * @param username
	 * @return
	 */
	public List<String> loadLDAPUserTokens(String username) {
		Table tUser = new Table();
		tUser.setName("xtcasUser");
		List<Column> columns = new ArrayList<>();
		columns.add(new Column("KeyText", DataType.STRING));
		columns.add(new Column("UserSecurityToken", DataType.STRING));
		columns.add(new Column("Memberships", DataType.STRING));
		tUser.setColumns(columns);
		Row userEntry = new Row();
		userEntry.setValues(Arrays.asList(new Value(username, null), new Value("", null), new Value("", null)));
		tUser.addRow(userEntry);

		// dabei sollte nur eine ROW rauskommen, da jeder User eindeutig sein müsste
		Table membershipsFromUser = unsecurelyGetIndexView(tUser);
		List<String> userSecurityTokens = new ArrayList<>();

		if (!membershipsFromUser.getRows().isEmpty()) {
			String result = membershipsFromUser.getRows().get(0).getValues().get(2) != null
					? membershipsFromUser.getRows().get(0).getValues().get(2).getStringValue()
					: "";

			// alle SecurityTokens werden in der Datenbank mit Leerzeile und Raute voneinander getrennt
			userSecurityTokens = Stream.of(result.split("#"))//
					.map(String::trim)//
					.collect(Collectors.toList());

			// überprüfen, ob der einzigartige userSecurityToken bereits in der Liste der Memberships vorhanden war, wenn nicht, dann hinzufügen
			String uniqueUserToken = membershipsFromUser.getRows().get(0).getValues().get(1) != null
					? membershipsFromUser.getRows().get(0).getValues().get(1).getStringValue().replace("#", "").trim()
					: "";
			if (!userSecurityTokens.contains(uniqueUserToken))
				userSecurityTokens.add(uniqueUserToken);
		} else {
			// falls der User nicht in der Datenbank gefunden wurde, wird sein Benutzername als einzigartiger userSecurityToken verwendet
			userSecurityTokens.add(username);
		}
		return userSecurityTokens;
	}
}
