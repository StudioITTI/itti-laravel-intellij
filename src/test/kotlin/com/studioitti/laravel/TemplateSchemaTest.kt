package com.studioitti.laravel

import com.studioitti.laravel.contrib.References
import com.intellij.codeInsight.daemon.impl.HighlightInfo
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.yaml.psi.YAMLKeyValue

/** SPEC 1.3: list variants, list embeds, `rel.create`, `$listVariant` and layout conditions. */
class TemplateSchemaTest : BasePlatformTestCase() {

	private val d = "$"

	override fun setUp() {
		super.setUp()
		fun add(path: String, text: String) = myFixture.addFileToProject(path, text.trimIndent())
		add("artisan", "")
		add("app/Http/Controllers/BaseInertiaCRUDController.php", "<?php namespace App\\Http\\Controllers; abstract class BaseInertiaCRUDController {}")
		add("database/migrations/0001_create_users_table.php", """
			<?php
			return new class {
				public function up(): void {
					Schema::create('users', function (Blueprint ${d}table) {
						${d}table->id();
						${d}table->string('name');
						${d}table->string('status');
					});
					Schema::create('admin_logins', function (Blueprint ${d}table) {
						${d}table->id();
						${d}table->string('ip');
					});
				}
			};
		""")
		add("app/Domains/Users/User.php", """
			<?php
			namespace App\Domains\Users;
			class User implements \App\Contracts\ModelSchema\IHasModelSchema {}
		""")
		add("app/Domains/Users/ModelSchema.yaml", """
			fields:
			  status:
			    options:
			      - value: draft
			        title: Draft
			      - value: published
			        titleKey: admin.published
			  attrs:
			    fields:
			      size:
			        options: [small, large]
			  lines:
			    array-item:
			      fields:
			        qty:
			          label: Qty
			        kind:
			          options:
			            - box: Box
			            - bag: Bag
		""")
		add("app/Domains/Users/ListSchema.yaml", "list:\n  columns: [name]\nlists:\n  page:\n    columns: [name]\n")
		add("app/Domains/Users/UsersCtrl.php", """
			<?php
			namespace App\Domains\Users;
			class UsersCtrl extends \App\Http\Controllers\BaseInertiaCRUDController {
				protected ?string ${d}listVariant = 'page';
				public function __construct(User ${d}model) {}
			}
		""")
		add("app/Domains/AdminLogins/AdminLogin.php", """
			<?php
			namespace App\Domains\AdminLogins;
			class AdminLogin implements \App\Contracts\ModelSchema\IHasModelSchema {}
		""")
		add("app/Domains/AdminLogins/UsersLoginsCtrl.php", """
			<?php
			namespace App\Domains\AdminLogins;
			class UsersLoginsCtrl extends \App\Http\Controllers\BaseInertiaCRUDController {
				public function __construct(AdminLogin ${d}model) {}
			}
		""")
		add("routes/admin.php", """
			<?php
			use App\Domains\Users\UsersCtrl;
			use App\Domains\AdminLogins\UsersLoginsCtrl;
			itti_resource_route('users', UsersCtrl::class);
			itti_resource_route('users.logins', UsersLoginsCtrl::class, ['index', 'edit']);
		""")
	}

	/** Adds the file, or replaces the text of one already there. */
	private fun put(path: String, text: String): com.intellij.openapi.vfs.VirtualFile {
		val existing = myFixture.tempDirFixture.getFile(path) ?: return myFixture.addFileToProject(path, text).virtualFile
		com.intellij.openapi.application.WriteAction.runAndWait<Throwable> { com.intellij.openapi.vfs.VfsUtil.saveText(existing, text) }
		return existing
	}

	private fun refs(path: String, text: String): List<List<PsiElement>> {
		val file = put(path, text.trimIndent())
		myFixture.configureFromExistingVirtualFile(file)
		val host = myFixture.file.findReferenceAt(myFixture.caretOffset)!!.element
		return References.of(host).map { ref -> (ref as PsiPolyVariantReference).multiResolve(false).mapNotNull { it.element } }
	}

	private fun warnings(path: String, text: String): List<String> {
		myFixture.configureFromExistingVirtualFile(put(path, text.trimIndent()))
		return myFixture.doHighlighting()
			.filter { it.severity >= HighlightSeverity.WEAK_WARNING && it.description != null }
			.map(HighlightInfo::getDescription)
	}

	private fun completions(path: String, text: String): List<String> {
		myFixture.configureFromExistingVirtualFile(put(path, text))
		myFixture.completeBasic()
		return myFixture.lookupElementStrings.orEmpty()
	}

	private val edit = "app/Domains/Users/EditSchema.yaml"

	fun testListVariantFieldsAreChecked() {
		val own = warnings("app/Domains/Users/ListSchema.yaml", "lists:\n  page:\n    columns:\n      - nope\n      - field: name\n    filters:\n      always: [nope2]\n")
		assertEquals(listOf("Unknown field 'nope' on User", "Unknown field 'nope2' on User"), own)
	}

	fun testEmbedColumnsAreTheChildModelsFields() {
		val r = refs(edit, "edit:\n  formLayout:\n    - list: users.logins\n      columns: [i<caret>p]\n")
		assertEquals("'ip'", r.single().single().text)
		val w = warnings(edit, "edit:\n  formLayout:\n    - list: users.logins\n      columns: [ip, nope]\n      sort: {field: asc}\n")
		assertEquals(listOf("Unknown field 'nope' on AdminLogin"), w)
	}

	fun testRelCreateIsAResource() {
		assertEquals("'users'", refs("app/Domains/Users/ModelSchema.yaml", "fields:\n  roles:\n    rel:\n      name: roles\n      create: us<caret>ers\n").single().first().text)
		assertTrue(warnings("app/Domains/Users/ModelSchema.yaml", "fields:\n  roles:\n    rel:\n      name: roles\n      create: nope\n")
			.contains("Unknown resource 'nope' (no itti_resource_route)"))
	}

	fun testListVariantProperty() {
		val ctrl = """
			<?php
			namespace App\Domains\Users;
			class UsersCtrl extends \App\Http\Controllers\BaseInertiaCRUDController {
				protected ?string ${d}listVariant = 'pa<caret>ge';
				public function __construct(User ${d}model) {}
			}
		"""
		assertEquals("page", (refs("app/Domains/Users/UsersCtrl.php", ctrl).single().single() as YAMLKeyValue).keyText)
		val w = warnings("app/Domains/Users/OtherCtrl.php", """
			<?php
			namespace App\Domains\Users;
			class OtherCtrl extends \App\Http\Controllers\BaseInertiaCRUDController {
				protected ?string ${d}listVariant = 'nope';
				public function __construct(User ${d}model) {}
			}
		""")
		assertTrue(w.toString(), w.contains("No list variant 'nope' in User's ListSchema.yaml"))
	}

	fun testConditionValuesAreNotFields() {
		val w = warnings(edit, """
			edit:
			  formLayout:
			    - field: name
			      when: {status: [draft, published]}
			    - section: [name]
			      whenNot:
			        status:
			          - draft
			      whenEmpty: {name: true}
		""")
		assertEquals(emptyList<String>(), w)
	}

	fun testConditionKeysAreFields() {
		assertEquals("status", (refs(edit, "edit:\n  formLayout:\n    - field: name\n      when: {sta<caret>tus: draft}\n").single().first() as YAMLKeyValue).keyText)
		assertEquals(listOf("Unknown field 'nope' on User"), warnings(edit, "edit:\n  formLayout:\n    - field: name\n      when:\n        nope: x\n"))
		// dotted keys reach into json
		assertEquals("size", (refs(edit, "edit:\n  formLayout:\n    - name\n    - field: attrs\n      whenAny: {attrs.si<caret>ze: small}\n")[1].single() as YAMLKeyValue).keyText)
	}

	fun testConditionKeysInARepeaterItemAreItemFields() {
		val item = "edit:\n  formLayout:\n    - repeater: lines\n      item:\n        - field: qty\n          when: {%s: 1}\n"
		assertEquals("qty", (refs(edit, item.format("q<caret>ty")).single().single() as YAMLKeyValue).keyText)
		assertEquals(listOf("Repeater 'lines' items have no field 'nope'"), warnings(edit, item.format("nope")))
	}

	fun testConditionValueCompletionAndNavigation() {
		assertEquals(listOf("draft", "published"), completions(edit, "edit:\n  formLayout:\n    - field: name\n      when: {status: <caret>}\n").sorted())
		assertEquals(listOf("draft", "published"), completions(edit, "edit:\n  formLayout:\n    - field: name\n      whenNot:\n        status: [draft, <caret>]\n").sorted())
		assertEquals(listOf("large", "small"), completions(edit, "edit:\n  formLayout:\n    - field: name\n      when: {attrs.size: <caret>}\n").sorted())
		assertEquals(listOf("bag", "box"), completions(edit, "edit:\n  formLayout:\n    - repeater: lines\n      item:\n        - field: qty\n          when: {kind: <caret>}\n").sorted())
		assertEquals(listOf("false", "true"), completions(edit, "edit:\n  formLayout:\n    - field: name\n      whenEmpty: {name: <caret>}\n").sorted())
		assertEquals("draft", refs(edit, "edit:\n  formLayout:\n    - field: name\n      when: {status: dr<caret>aft}\n").single().single().text)
	}

	fun testConditionKeyBeingTyped() {
		val names = completions(edit, "edit:\n  formLayout:\n    - field: name\n      when:\n        sta<caret>\n")
		assertTrue(names.toString(), names.contains("status") || myFixture.editor.document.text.contains("status"))
	}

	fun testRegistryConditions() {
		val block = """
			<?php return ['hero' => [
				'fields' => ['layout' => ['options' => ['wide', ['value' => 'narrow', 'title' => 'Narrow']]], 'title' => []],
				'formLayout' => [['field' => 'title', 'when' => ['%s' => ['wide', '%s']]]],
			]];
		"""
		assertEquals(emptyList<String>(), warnings("config/cms-blocks.php", block.format("layout", "narrow")))
		assertEquals(listOf("No field 'nope' in this entry's fields"), warnings("config/cms-popups.php", block.format("nope", "narrow")))
		assertEquals("'layout'", refs("config/a/cms-blocks.php", block.format("lay<caret>out", "narrow")).single().single().text)
		assertEquals("'narrow'", refs("config/b/cms-blocks.php", block.format("layout", "nar<caret>row")).single().single().text)
	}

	/** The tenants branch mirrors a package table under a configured name. */
	fun testTableNamedByConfig() {
		myFixture.addFileToProject("config/world.php", "<?php return ['migrations' => ['countries' => ['table_name' => 'world_countries']]];")
		val migration = myFixture.addFileToProject("database/migrations/tenant/0004_create_world_mirror_tables.php", """
			<?php
			return new class {
				public function up(): void {
					Schema::create(config('world.migrations.countries.table_name', 'countries'), function (Blueprint ${d}table) {
						${d}table->string('iso2', 2);
					});
					Schema::create(config('world.migrations.cities.table_name', 'cities'), function (Blueprint ${d}table) {
						${d}table->string('name');
					});
				}
			};
		""".trimIndent())
		assertEquals(listOf("iso2"), com.studioitti.laravel.model.Migrations.columns(migration, "world_countries").keys.toList())
		assertEquals(listOf("name"), com.studioitti.laravel.model.Migrations.columns(migration, "cities").keys.toList())
	}

	fun testModuleGates() {
		myFixture.addFileToProject("config/modules.php", "<?php return ['modules' => ['core' => [], 'finance' => []]];")
		assertEquals("'finance'", refs(edit, "edit:\n  formLayout:\n    - field: name\n      module: fin<caret>ance\n").single().single().text)
		assertEquals(listOf("Unknown module 'nope' (config/modules.php)"),
			warnings("app/Domains/Users/ListSchema.yaml", "list:\n  columns:\n    - field: name\n      module: nope\n    - field: status\n      module: ~\n"))
		// a field named `module` is not a gate
		assertEquals(emptyList<String>(), warnings("app/Domains/Users/ModelSchema.yaml", "fields:\n  module: text\n  status:\n    module: finance\n"))
		assertEquals(listOf("core", "finance"), completions(edit, "edit:\n  formLayout:\n    - field: name\n      module: <caret>\n").sorted())
	}
}
