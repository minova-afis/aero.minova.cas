package aero.minova.cas.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.Assert.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.mockito.MockitoAnnotations;
import org.mockito.Spy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;

import aero.minova.cas.CoreApplicationSystemApplication;
import aero.minova.cas.CustomLogger;
import aero.minova.cas.api.domain.Column;
import aero.minova.cas.api.domain.DataType;
import aero.minova.cas.api.domain.ProcedureException;
import aero.minova.cas.api.domain.Row;
import aero.minova.cas.api.domain.Table;
import aero.minova.cas.api.domain.Value;
import lombok.val;

//benötigt, damit JUnit-Tests nicht abbrechen
@SpringBootTest(classes = CoreApplicationSystemApplication.class, properties = { "application.runner.enabled=false" })
class SecurityServiceTests {
	@Autowired
	private SecurityService securityService;

	@Spy
	private SecurityService spySecurityService;

	@BeforeEach
	void setUp() {
		MockitoAnnotations.initMocks(this);
		spySecurityService = spy(securityService);
	}

	@DisplayName("Row-Level-Security ohne Rollen")
	@WithMockUser(username = "user", roles = {})
	@Test
	void test_rowLevelSecurityWithNoRoles() {
		List<Row> userGroups = new ArrayList<>();

		assertThat(SecurityService.rowLevelSecurity(false, userGroups))//
				.isEqualTo("\r\nand ( ( SecurityToken IS NULL ) )");
		assertThat(SecurityService.rowLevelSecurity(true, userGroups))//
				.isEqualTo("\r\nwhere ( ( SecurityToken IS NULL ) )");
	}

	@DisplayName("Row-Level-Security mit mehreren Rollen")
	@WithMockUser(username = "user", roles = { "user", "dispatcher", "codemonkey" })
	@Test
	void test_rowLevelSecurityMultipleRoles() {
		List<Row> userGroups = new ArrayList<>();
		Row inputRow = new Row();
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value("user", null));
		inputRow.addValue(new Value(true, null));
		userGroups.add(inputRow);

		inputRow = new Row();
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value("dispatcher", null));
		inputRow.addValue(new Value(true, null));
		userGroups.add(inputRow);

		inputRow = new Row();
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value("codemonkey", null));
		inputRow.addValue(new Value(true, null));
		userGroups.add(inputRow);
		assertThat(SecurityService.rowLevelSecurity(false, userGroups))//
				.isEqualTo("\r\nand ( ( SecurityToken IS NULL )" + "\r\nor ( SecurityToken IN ('user','dispatcher','codemonkey') ) )");
		assertThat(SecurityService.rowLevelSecurity(true, userGroups))//
				.isEqualTo("\r\nwhere ( ( SecurityToken IS NULL )" + "\r\nor ( SecurityToken IN ('user','dispatcher','codemonkey') ) )");
	}

	@DisplayName("Row-Level-Security mit mehreren Rollen, aber eine darf alle Spalten sehen")
	@WithMockUser(username = "user", roles = { "user", "dispatcher", "codemonkey" })
	@Test
	void test_rowLevelSecurityWithOneAuthenticatedRole() {
		List<Row> userGroups = new ArrayList<>();
		Row inputRow = new Row();
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value("user", null));
		inputRow.addValue(new Value(true, null));
		userGroups.add(inputRow);

		inputRow = new Row();
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value("dispatcher", null));
		inputRow.addValue(new Value(true, null));
		userGroups.add(inputRow);

		inputRow = new Row();
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value("codemonkey", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);
		assertThat(SecurityService.rowLevelSecurity(false, userGroups))//
				.isEmpty();
	}

	@DisplayName("Frage nach mehreren Spalten, bekomme alle zurück.")
	@WithMockUser(username = "user", roles = { "dispatcher" })
	@Test
	void test_ViewStringWithAuthenticatedUser() {
		val inputTable = new Table();
		inputTable.setName("vJournalIndexTest");
		inputTable.addColumn(new Column("OrderReceiverKey", DataType.INTEGER));
		inputTable.addColumn(new Column("ServiceKey", DataType.STRING));
		inputTable.addColumn(new Column("ChargedQuantity", DataType.STRING));
		inputTable.addColumn(new Column("&", DataType.BOOLEAN));
		List<Row> userGroups = new ArrayList<>();
		Row inputRow = new Row();
		inputRow.addValue(new Value("vJournalIndexTest", null));
		inputRow.addValue(new Value("dispatcher", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);

		List<Column> resultColumns = new ArrayList<>();
		resultColumns.add(new Column("OrderReceiverKey", DataType.INTEGER));
		resultColumns.add(new Column("ServiceKey", DataType.STRING));
		resultColumns.add(new Column("ChargedQuantity", DataType.STRING));

		Table result = securityService.columnSecurity(inputTable, userGroups);
		assertThat(result.getColumns().equals(resultColumns));
	}

	@DisplayName("Frage nach mehreren Spalten, bekomme aber nur die mit Berechtigung zurück.")
	@WithMockUser(username = "admin")
	@Test
	void test_ViewStringWithAuthenticatedUserButOneBlockedColumn() {
		val inputTable = new Table();
		inputTable.setName("vJournalIndexTest");
		inputTable.addColumn(new Column("OrderReceiverKey", DataType.INTEGER));
		inputTable.addColumn(new Column("ServiceKey", DataType.STRING));
		inputTable.addColumn(new Column("ChargedQuantity", DataType.STRING));
		inputTable.addColumn(new Column("&", DataType.BOOLEAN));
		List<Row> userGroups = new ArrayList<>();
		Row inputRow = new Row();
		inputRow.addValue(new Value("vJournalIndexTest", null));
		inputRow.addValue(new Value("admin", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);

		List<Column> resultColumns = new ArrayList<>();
		resultColumns.add(new Column("OrderReceiverKey", DataType.INTEGER));
		resultColumns.add(new Column("ChargedQuantity", DataType.STRING));

		Table result = securityService.columnSecurity(inputTable, userGroups);
		assertThat(result.getColumns().equals(resultColumns));
	}

	@DisplayName("Mehrere Rollen mit Einschränkungen")
	@WithMockUser(username = "admin", roles = { "admin", "dispo" })
	@Test
	void test_ViewStringWithAuthenticatedUserButMultipleBlockedColumn() {
		val inputTable = new Table();
		inputTable.setName("vJournalIndexTest");
		inputTable.addColumn(new Column("OrderReceiverKey", DataType.INTEGER));
		inputTable.addColumn(new Column("ServiceKey", DataType.STRING));
		inputTable.addColumn(new Column("ChargedQuantity", DataType.STRING));
		inputTable.addColumn(new Column("&", DataType.BOOLEAN));
		List<Row> userGroups = new ArrayList<>();
		Row inputRow = new Row();
		inputRow.addValue(new Value("vJournalIndexTest", null));
		inputRow.addValue(new Value("admin", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);
		inputRow = new Row();
		inputRow.addValue(new Value("vJournalIndexTest", null));
		inputRow.addValue(new Value("dispo", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);

		List<Column> resultColumns = new ArrayList<>();
		resultColumns.add(new Column("OrderReceiverKey", DataType.INTEGER));
		resultColumns.add(new Column("ServiceKey", DataType.STRING));
		resultColumns.add(new Column("ChargedQuantity", DataType.STRING));

		Table result = securityService.columnSecurity(inputTable, userGroups);
		assertThat(result.getColumns().equals(resultColumns));
	}

	@DisplayName("Frage nach geblockter Spalte mit Wert, bekomme nur sichtbare Spalten ohne Abfrage auf Wert")
	@WithMockUser(username = "admin", roles = { "admin" })
	@Test
	void test_ViewStringWithAuthenticatedUserButBlockedWhereClause() {
		val inputTable = new Table();
		inputTable.setName("vJournalIndexTest");
		inputTable.addColumn(new Column("OrderReceiverKey", DataType.INTEGER));
		inputTable.addColumn(new Column("ServiceKey", DataType.STRING));
		inputTable.addColumn(new Column("ChargedQuantity", DataType.STRING));
		inputTable.addColumn(new Column("&", DataType.BOOLEAN));
		{
			Row inputRow = new Row();
			inputRow.addValue(new Value("", null));
			inputRow.addValue(new Value("3", ">"));
			inputRow.addValue(new Value("", null));
			inputRow.addValue(new Value(false, null));
			inputTable.addRow(inputRow);
		}
		List<Row> userGroups = new ArrayList<>();
		Row inputRow = new Row();
		inputRow.addValue(new Value("vJournalIndexTest", null));
		inputRow.addValue(new Value("admin", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);

		List<Column> resultColumns = new ArrayList<>();
		resultColumns.add(new Column("OrderReceiverKey", DataType.INTEGER));
		resultColumns.add(new Column("ChargedQuantity", DataType.STRING));

		Table result = securityService.columnSecurity(inputTable, userGroups);
		assertThat(result.getColumns().equals(resultColumns));
	}

	@DisplayName("User hat keine Berechtigung, um auf Tabelle zuzugreifen, aber hat einen Eintrag in der tColumnSecurity")
	@WithMockUser(username = "admin", roles = { "afis" })
	@Test
	void test_ViewStringWithUnauthenticatedUserWithBlockedColumns() throws Exception {
		val inputTable = new Table();
		inputTable.setName("vJournalIndexTest");
		inputTable.addColumn(new Column("OrderReceiverKey", DataType.INTEGER));
		inputTable.addColumn(new Column("ServiceKey", DataType.STRING));
		inputTable.addColumn(new Column("ChargedQuantity", DataType.STRING));
		inputTable.addColumn(new Column("&", DataType.BOOLEAN));
		{
			Row inputRow = new Row();
			inputRow.addValue(new Value("0", ">"));
			inputRow.addValue(new Value("3", ">"));
			inputRow.addValue(new Value("5", ">"));
			inputRow.addValue(new Value(false, null));
			inputTable.addRow(inputRow);
		}
		List<Row> userGroups = new ArrayList<>();
		Row inputRow = new Row();
		inputRow.addValue(new Value("vWorkingTimeIndex2", null));
		inputRow.addValue(new Value("afis", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);
		Table mockResult = new Table();

		CustomLogger logger = Mockito.mock(CustomLogger.class);
		spySecurityService.customLogger = logger;

		doReturn(mockResult).when(spySecurityService).unsecurelyGetIndexView(Mockito.any());

		Throwable exception = assertThrows(RuntimeException.class, () -> spySecurityService.columnSecurity(inputTable, userGroups));
		assertThat(exception).hasMessage("msg.ColumnSecurityError %admin %vJournalIndexTest");

	}

	@DisplayName("Frage nach Tabelle (*), bekomme berechitgte Spalten zurück.")
	@WithMockUser(username = "admin", roles = { "admin" })
	@Test
	void test_ViewStringWithAuthenticatedUserWithNoHead() {
		val inputTable = new Table();
		inputTable.setName("vJournalIndexTest");
		List<Row> userGroups = new ArrayList<>();
		Row inputRow = new Row();
		inputRow.addValue(new Value("vJournalIndexTest", null));
		inputRow.addValue(new Value("admin", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);

		List<Column> resultColumns = new ArrayList<>();
		resultColumns.add(new Column("OrderReceiverKey", DataType.INTEGER));
		resultColumns.add(new Column("ChargedQuantity", DataType.STRING));

		Table result = securityService.columnSecurity(inputTable, userGroups);
		assertThat(result.getColumns().equals(resultColumns));
	}

	@DisplayName("Frage nach mehreren Spalten mit bestimmten Werten, bekomme alle zurück, da berechtigt, aber eine Rolle hätte keine Berechtigung.")
	@WithMockUser(username = "admin", roles = { "dispatcher", "user" })
	@Test
	void test_ViewStringWithOneAuthenticatedUserWithNoBlockedColumns() {
		val inputTable = new Table();
		inputTable.setName("vJournalIndexTest");
		inputTable.addColumn(new Column("OrderReceiverKey", DataType.INTEGER));
		inputTable.addColumn(new Column("ServiceKey", DataType.STRING));
		inputTable.addColumn(new Column("ChargedQuantity", DataType.STRING));
		inputTable.addColumn(new Column("&", DataType.BOOLEAN));
		{
			Row inputRow = new Row();
			inputRow.addValue(new Value("0", ">"));
			inputRow.addValue(new Value("3", ">"));
			inputRow.addValue(new Value("5", ">"));
			inputRow.addValue(new Value(false, null));
			inputTable.addRow(inputRow);
		}
		List<Row> userGroups = new ArrayList<>();
		Row inputRow = new Row();
		inputRow.addValue(new Value("vJournalIndexTest", null));
		inputRow.addValue(new Value("dispatcher", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);
		inputRow.addValue(new Value("vJournalIndexTest", null));
		inputRow.addValue(new Value("user", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);

		List<Column> resultColumns = new ArrayList<>();
		resultColumns.add(new Column("OrderReceiverKey", DataType.INTEGER));
		resultColumns.add(new Column("ServiceKey", DataType.STRING));
		resultColumns.add(new Column("ChargedQuantity", DataType.STRING));

		Table result = securityService.columnSecurity(inputTable, userGroups);
		assertThat(result.getColumns().equals(resultColumns));
	}

	@DisplayName("Frage nach mehreren Spalten mit bestimmten Werten, bekomme alle zurück, da eine Rolle für die gesamte Table berechtigt ist.")
	@WithMockUser(username = "admin", roles = { "admin", "dispatcher", "user" })
	@Test
	void test_ViewStringWithMultipleAuthenticatedUserWithNoBlockedColumns() {
		val inputTable = new Table();
		inputTable.setName("vJournalIndexTest");
		inputTable.addColumn(new Column("OrderReceiverKey", DataType.INTEGER));
		inputTable.addColumn(new Column("ServiceKey", DataType.STRING));
		inputTable.addColumn(new Column("ChargedQuantity", DataType.STRING));
		inputTable.addColumn(new Column("&", DataType.BOOLEAN));

		List<Row> userGroups = new ArrayList<>();
		Row inputRow = new Row();
		inputRow.addValue(new Value("vJournalIndexTest", null));
		inputRow.addValue(new Value("admin", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);
		inputRow = new Row();
		inputRow.addValue(new Value("vJournalIndexTest", null));
		inputRow.addValue(new Value("dispatcher", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);
		inputRow.addValue(new Value("vJournalIndexTest", null));
		inputRow.addValue(new Value("user", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);

		List<Column> resultColumns = new ArrayList<>();
		resultColumns.add(new Column("OrderReceiverKey", DataType.INTEGER));
		resultColumns.add(new Column("ServiceKey", DataType.STRING));
		resultColumns.add(new Column("ChargedQuantity", DataType.STRING));
		Table mockResult = new Table();
		mockResult.addColumns(resultColumns);

		Table result = securityService.columnSecurity(inputTable, userGroups);
		assertThat(result.getColumns().equals(resultColumns));
	}

	@DisplayName("ExtractUserTokens keine Ausnahmen")
	@WithMockUser(username = "user", roles = {})
	@Test
	void test_extractUserTokens() {
		List<Row> userGroups = new ArrayList<>();
		Row inputRow = new Row();
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value("user", null));
		inputRow.addValue(new Value(true, null));
		userGroups.add(inputRow);

		inputRow = new Row();
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value("dispatcher", null));
		inputRow.addValue(new Value(true, null));
		userGroups.add(inputRow);

		inputRow = new Row();
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value("codemonkey", null));
		inputRow.addValue(new Value(true, null));
		userGroups.add(inputRow);
		List<String> resultList = SecurityService.extractUserTokens(userGroups);
		assertThat(resultList).hasSize(3).containsExactly("user", "dispatcher", "codemonkey");
	}

	@DisplayName("ExtractUserTokens eine Ausnahmen")
	@WithMockUser(username = "user", roles = { "user", "dispatcher", "codemonkey" })
	@Test
	void test_extractUserTokensGetEmptyStringBack() {
		List<Row> userGroups = new ArrayList<>();
		Row inputRow = new Row();
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value("user", null));
		inputRow.addValue(new Value(false, null));
		userGroups.add(inputRow);

		inputRow = new Row();
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value("dispatcher", null));
		inputRow.addValue(new Value(true, null));
		userGroups.add(inputRow);

		inputRow = new Row();
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value("codemonkey", null));
		inputRow.addValue(new Value(true, null));
		userGroups.add(inputRow);
		List<String> resultList = SecurityService.extractUserTokens(userGroups);

		assertThat(resultList).isEmpty();
	}

	@DisplayName("getPrivilegePermission-Rows überprüfen, ob alle Privilegien übernommen werden")
	@WithMockUser(username = "user", roles = { "user", "dispatcher", "codemonkey" })
	@Test
	void test_getPrivilegePermission() {

		List<Row> mockResult = new ArrayList<>();
		Row inputRow = new Row();
		inputRow.addValue(new Value("test", null));
		inputRow.addValue(new Value("ROLE_user", null));
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value(false, null));
		mockResult.add(inputRow);

		inputRow = new Row();
		inputRow.addValue(new Value("test", null));
		inputRow.addValue(new Value("ROLE_dispatcher", null));
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value(true, null));
		mockResult.add(inputRow);

		inputRow = new Row();
		inputRow.addValue(new Value("test", null));
		inputRow.addValue(new Value("ROLE_codemonkey", null));
		inputRow.addValue(new Value("", null));
		inputRow.addValue(new Value(true, null));
		mockResult.add(inputRow);

		Mockito.doAnswer(returnsFirstArg()).when(spySecurityService).unsecurelyGetIndexView(Mockito.any());
		Mockito.doNothing().when(spySecurityService).loadAllPrivileges();

		List<Row> result = spySecurityService.getPrivilegePermissions("test");
		assertThat(result).hasSize(3);
		assertThat(result.get(2).getValues().get(1).getStringValue()).isEqualTo(mockResult.get(0).getValues().get(1).getStringValue());
		assertThat(result.get(1).getValues().get(1).getStringValue()).isEqualTo(mockResult.get(1).getValues().get(1).getStringValue());
		assertThat(result.get(0).getValues().get(1).getStringValue()).isEqualTo(mockResult.get(2).getValues().get(1).getStringValue());
	}

	private Table groupRowResult(String groupTokens, boolean rowLevelSecurity) {
		Table result = new Table();
		result.addColumn(new Column("PrivilegeKeyText", DataType.STRING));
		result.addColumn(new Column("SecurityToken", DataType.STRING));
		result.addColumn(new Column("RowLevelSecurity", DataType.BOOLEAN));
		Row row = new Row();
		row.addValue(new Value("test", null));
		row.addValue(new Value(groupTokens, null));
		row.addValue(new Value(rowLevelSecurity, null));
		result.addRow(row);
		return result;
	}

	@DisplayName("Platzhalter $user: Mitglied der Gruppe erhält zusätzlich seinen Login-Namen als Token")
	@WithMockUser(username = "janiak", authorities = { "G_SIS_User" })
	@Test
	void test_getPrivilegePermissionUserPlaceholderMember() {
		Mockito.doReturn(groupRowResult("#G_SIS_User#$user", true)).when(spySecurityService).unsecurelyGetIndexView(Mockito.any());
		Mockito.doNothing().when(spySecurityService).loadAllPrivileges();

		List<Row> result = spySecurityService.getPrivilegePermissions("test");

		assertThat(result).extracting(r -> r.getValues().get(1).getStringValue()).containsExactlyInAnyOrder("G_SIS_User", "janiak");
		assertThat(result).allMatch(r -> Boolean.TRUE.equals(r.getValues().get(2).getBooleanValue()));
	}

	@DisplayName("Platzhalter $user: Kein Mitglied der Gruppe, der Platzhalter wirkt nicht")
	@WithMockUser(username = "janiak", authorities = { "other" })
	@Test
	void test_getPrivilegePermissionUserPlaceholderNoMember() {
		Mockito.doReturn(groupRowResult("#G_SIS_User#$user", true)).when(spySecurityService).unsecurelyGetIndexView(Mockito.any());
		Mockito.doNothing().when(spySecurityService).loadAllPrivileges();

		assertThat(spySecurityService.getPrivilegePermissions("test")).isEmpty();
	}

	@DisplayName("Platzhalter $user: Die Abfrage enthält Muster für Platzhalter am Ende und in der Mitte")
	@WithMockUser(username = "janiak", authorities = { "G_SIS_User" })
	@Test
	void test_getPrivilegePermissionUserPlaceholderQuery() {
		org.mockito.ArgumentCaptor<Table> captor = org.mockito.ArgumentCaptor.forClass(Table.class);
		Mockito.doReturn(new Table()).when(spySecurityService).unsecurelyGetIndexView(captor.capture());
		Mockito.doNothing().when(spySecurityService).loadAllPrivileges();

		spySecurityService.getPrivilegePermissions("test");

		assertThat(captor.getValue().getRows()).extracting(r -> r.getValues().get(1).getStringValue()).contains("%#$user", "%#$user#%");
	}

	@DisplayName("Platzhalter $user wird nicht als Authority an den Benutzer vergeben")
	@Test
	void test_loadUserGroupPrivilegesIgnoresPlaceholder() {
		Mockito.doAnswer(inv -> groupRowResult2("G_SIS_User", "#G_SIS_User#$user")).when(spySecurityService).unsecurelyGetIndexView(Mockito.any());

		List<String> tokens = new ArrayList<>(List.of("G_SIS_User"));
		val authorities = spySecurityService.loadUserGroupPrivileges("janiak", tokens, new ArrayList<>());

		assertThat(authorities).extracting(a -> a.getAuthority()).containsExactly("G_SIS_User");
	}

	private Table groupRowResult2(String keyText, String securityToken) {
		Table result = new Table();
		result.addColumn(new Column("KeyText", DataType.STRING));
		result.addColumn(new Column("SecurityToken", DataType.STRING));
		Row row = new Row();
		row.addValue(new Value(keyText, null));
		row.addValue(new Value(securityToken, null));
		result.addRow(row);
		return result;
	}

	@DisplayName("Row-Level-Security: Hochkommas in Tokens werden maskiert")
	@Test
	void test_rowLevelSecurityEscapesQuotes() {
		Row row = new Row();
		row.addValue(new Value("test", null));
		row.addValue(new Value("o'brien", null));
		row.addValue(new Value(true, null));

		assertThat(SecurityService.rowLevelSecurity(true, List.of(row))).contains("'o''brien'");
	}

	private Table xtcasUserResult(String userSecurityToken) {
		Table result = new Table();
		result.addColumn(new Column("KeyText", DataType.STRING));
		result.addColumn(new Column("UserSecurityToken", DataType.STRING));
		result.addColumn(new Column("Memberships", DataType.STRING));
		if (userSecurityToken != null) {
			Row row = new Row();
			row.addValue(new Value("janiak", null));
			row.addValue(new Value(userSecurityToken, null));
			row.addValue(new Value("", null));
			result.addRow(row);
		}
		return result;
	}

	private void loginWithLdapAttribute(String attributeName, String value) {
		var essence = new org.springframework.security.ldap.userdetails.LdapUserDetailsImpl.Essence();
		essence.setUsername("janiak");
		essence.setDn("cn=janiak,dc=minova,dc=com");
		essence.setPassword("pw");
		var details = new aero.minova.cas.ldap.CasLdapUserDetails(essence.createUserDetails(), java.util.Map.of(attributeName, value));
		org.springframework.security.core.context.SecurityContextHolder.getContext()
				.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(details, "pw",
						List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("G_SIS_User"))));
	}

	@DisplayName("Platzhalter $extensionAttribute1: Mitglied erhält den Wert des AD-Attributs als Token")
	@Test
	void test_getPrivilegePermissionAttributePlaceholder() {
		try {
			org.springframework.test.util.ReflectionTestUtils.setField(spySecurityService, "ldapUserAttributes", "extensionAttribute1");
			loginWithLdapAttribute("extensionAttribute1", "JANIAKL");
			Mockito.doReturn(groupRowResult("#$extensionAttribute1#G_SIS_User", true)).when(spySecurityService).unsecurelyGetIndexView(Mockito.any());
			Mockito.doNothing().when(spySecurityService).loadAllPrivileges();

			List<Row> result = spySecurityService.getPrivilegePermissions("test");

			assertThat(result).extracting(r -> r.getValues().get(1).getStringValue()).containsExactlyInAnyOrder("G_SIS_User", "JANIAKL");
		} finally {
			org.springframework.security.core.context.SecurityContextHolder.clearContext();
		}
	}

	@DisplayName("Platzhalter $extensionAttribute1: Die Abfrage enthält die Muster für das konfigurierte Attribut")
	@Test
	void test_getPrivilegePermissionAttributePlaceholderQuery() {
		try {
			org.springframework.test.util.ReflectionTestUtils.setField(spySecurityService, "ldapUserAttributes", "extensionAttribute1");
			loginWithLdapAttribute("extensionAttribute1", "JANIAKL");
			org.mockito.ArgumentCaptor<Table> captor = org.mockito.ArgumentCaptor.forClass(Table.class);
			Mockito.doReturn(new Table()).when(spySecurityService).unsecurelyGetIndexView(captor.capture());
			Mockito.doNothing().when(spySecurityService).loadAllPrivileges();

			spySecurityService.getPrivilegePermissions("test");

			assertThat(captor.getValue().getRows()).extracting(r -> r.getValues().get(1).getStringValue())
					.contains("%#$user", "%#$user#%", "%#$extensionAttribute1", "%#$extensionAttribute1#%");
		} finally {
			org.springframework.security.core.context.SecurityContextHolder.clearContext();
		}
	}

	@DisplayName("Platzhalter $extensionAttribute1: Ohne AD-Attribut gilt der UserSecurityToken aus xtcasUser")
	@WithMockUser(username = "janiak", authorities = { "G_SIS_User" })
	@Test
	void test_getPrivilegePermissionAttributePlaceholderFallsBackToXtcasUser() {
		org.springframework.test.util.ReflectionTestUtils.setField(spySecurityService, "ldapUserAttributes", "extensionAttribute1");
		Mockito.doAnswer(inv -> {
			Table input = inv.getArgument(0);
			return "xtcasUser".equals(input.getName()) ? xtcasUserResult("#JANIAKL") : groupRowResult("#$extensionAttribute1#G_SIS_User", true);
		}).when(spySecurityService).unsecurelyGetIndexView(Mockito.any());
		Mockito.doNothing().when(spySecurityService).loadAllPrivileges();

		List<Row> result = spySecurityService.getPrivilegePermissions("test");

		assertThat(result).extracting(r -> r.getValues().get(1).getStringValue()).containsExactlyInAnyOrder("G_SIS_User", "JANIAKL");
	}

	@DisplayName("Platzhalter $extensionAttribute1: Weder AD-Attribut noch xtcasUser, der Benutzer erhält keinen eigenen Token")
	@WithMockUser(username = "janiak", authorities = { "G_SIS_User" })
	@Test
	void test_getPrivilegePermissionAttributePlaceholderWithoutValue() {
		org.springframework.test.util.ReflectionTestUtils.setField(spySecurityService, "ldapUserAttributes", "extensionAttribute1");
		Mockito.doAnswer(inv -> {
			Table input = inv.getArgument(0);
			return "xtcasUser".equals(input.getName()) ? xtcasUserResult(null) : groupRowResult("#$extensionAttribute1#G_SIS_User", true);
		}).when(spySecurityService).unsecurelyGetIndexView(Mockito.any());
		Mockito.doNothing().when(spySecurityService).loadAllPrivileges();

		List<Row> result = spySecurityService.getPrivilegePermissions("test");

		assertThat(result).extracting(r -> r.getValues().get(1).getStringValue()).containsExactly("G_SIS_User");
	}

	@DisplayName("Platzhalter-Hilfsmethoden")
	@Test
	void test_placeholderHelpers() {
		assertThat(SecurityService.isPlaceholder("$user")).isTrue();
		assertThat(SecurityService.isPlaceholder("$extensionAttribute1")).isTrue();
		assertThat(SecurityService.isPlaceholder("$")).isFalse();
		assertThat(SecurityService.isPlaceholder("G_SIS_User")).isFalse();
		assertThat(SecurityService.isPlaceholder(null)).isFalse();
		assertThat(SecurityService.parseAttributeNames(" extensionAttribute1, mail ,,EXTENSIONATTRIBUTE1")).containsExactly("extensionAttribute1", "mail");
		assertThat(SecurityService.parseAttributeNames(null)).isEmpty();
	}

	@DisplayName("getPrivilegePermission-Rows überprüfen, aber es gibt keine UserGruppen")
	@WithMockUser(username = "user", roles = {})
	@Test
	void test_getPrivilegePermissionNoPermissions() {

		Mockito.doAnswer(returnsFirstArg()).when(spySecurityService).unsecurelyGetIndexView(Mockito.any());
		Mockito.doNothing().when(spySecurityService).loadAllPrivileges();

		List<Row> result = spySecurityService.getPrivilegePermissions("test");
		assertThat(result).isEmpty();
	}

	@DisplayName("Finde Spalte mit SecurityToken per findSecurityTokenColumn")
	@WithMockUser(username = "user", roles = {})
	@Test
	void test_findSecurityTokenColumn() throws ProcedureException {
		val inputTable = new Table();
		inputTable.setName("spTest");
		inputTable.addColumn(new Column("OrderReceiverKey", DataType.INTEGER));
		inputTable.addColumn(new Column("ServiceKey", DataType.STRING));
		inputTable.addColumn(new Column("ChargedQuantity", DataType.STRING));
		inputTable.addColumn(new Column("SecurityToken", DataType.STRING));
		inputTable.addColumn(new Column("&", DataType.BOOLEAN));

		int result = spySecurityService.findSecurityTokenColumn(inputTable);
		assertThat(result).isEqualTo(3);
	}

	@DisplayName("Wirf ProcedureException, wenn SecurityTokenSpalte nicht vorhanden")
	@WithMockUser(username = "user", roles = {})
	@Test
	void test_findSecurityTokenColumnNoSecurityTokenColumn() {
		val inputTable = new Table();
		inputTable.setName("spTest");
		inputTable.addColumn(new Column("OrderReceiverKey", DataType.INTEGER));
		inputTable.addColumn(new Column("ServiceKey", DataType.STRING));
		inputTable.addColumn(new Column("ChargedQuantity", DataType.STRING));
		inputTable.addColumn(new Column("&", DataType.BOOLEAN));

		CustomLogger logger = Mockito.mock(CustomLogger.class);
		spySecurityService.customLogger = logger;

		Throwable exception = assertThrows(ProcedureException.class, () -> spySecurityService.findSecurityTokenColumn(inputTable));
		assertThat(exception).hasMessage("msg.MissingSecurityTokenColumn");
	}

	@DisplayName("Überprüfe, ob SecurityToken in Row übereinstimmt mit vorhandenen SecurityTokens")
	@WithMockUser(username = "user", roles = {})
	@Test
	void test_checkRowForValidSecurityToken() {

		List<String> userGroups = new ArrayList<>();
		userGroups.add("tester");
		userGroups.add("user");
		userGroups.add("dispatcher");
		userGroups.add("codemonkey");

		Row rowToBeChecked = new Row();
		rowToBeChecked.addValue(new Value("", null));
		rowToBeChecked.addValue(new Value("dispatcher", null));
		rowToBeChecked.addValue(new Value("", null));
		rowToBeChecked.addValue(new Value(true, null));

		assertTrue(spySecurityService.isRowAccessValid(userGroups, rowToBeChecked, 1));
	}

	@DisplayName("Überprüfe, ob SecurityToken in Row nicht übereinstimmt mit vorhandenen SecurityTokens")
	@WithMockUser(username = "user", roles = {})
	@Test
	void test_checkRowForValidSecurityTokenNoMatch() {

		List<String> userGroups = new ArrayList<>();
		userGroups.add("tester");
		userGroups.add("user");
		userGroups.add("dispatcher");
		userGroups.add("codemonkey");

		Row rowToBeChecked = new Row();
		rowToBeChecked.addValue(new Value("", null));
		rowToBeChecked.addValue(new Value("admin", null));
		rowToBeChecked.addValue(new Value("", null));
		rowToBeChecked.addValue(new Value(true, null));

		assertFalse(spySecurityService.isRowAccessValid(userGroups, rowToBeChecked, 1));
	}
}