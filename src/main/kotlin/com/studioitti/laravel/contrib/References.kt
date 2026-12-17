package com.studioitti.laravel.contrib

import com.studioitti.laravel.lang.LangKeys
import com.studioitti.laravel.model.FieldPath
import com.studioitti.laravel.model.Models
import com.studioitti.laravel.model.PathMode
import com.studioitti.laravel.support.MdiIcons
import com.studioitti.laravel.support.PhpArrays
import com.intellij.lang.javascript.psi.JSArgumentList
import com.intellij.lang.javascript.psi.JSCallExpression
import com.intellij.lang.javascript.psi.JSLiteralExpression
import com.intellij.lang.javascript.psi.JSReferenceExpression
import com.intellij.openapi.util.TextRange
import com.intellij.psi.ElementManipulators
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttributeValue
import com.jetbrains.php.lang.psi.elements.ArrayCreationExpression
import com.jetbrains.php.lang.psi.elements.ArrayHashElement
import com.jetbrains.php.lang.psi.elements.AssignmentExpression
import com.jetbrains.php.lang.psi.elements.Function
import com.jetbrains.php.lang.psi.elements.Method
import com.jetbrains.php.lang.psi.elements.MethodReference
import com.jetbrains.php.lang.psi.elements.PhpAttribute
import com.jetbrains.php.lang.psi.elements.PhpClass
import com.jetbrains.php.lang.psi.elements.PhpReturn
import com.jetbrains.php.lang.psi.elements.StringLiteralExpression
import com.jetbrains.php.lang.psi.elements.Variable
import org.jetbrains.yaml.psi.YAMLKeyValue
import org.jetbrains.yaml.psi.YAMLMapping
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequenceItem

/** Every reference this plugin puts on a string, whichever language it is in. */
object References {
	/** `labelKey`, `hintKey`, `titleKey`, `textKey`, `htmlKey`, … */
	private val LANG_KEY = Regex("^[a-z]+Key$")
	private val SCHEMA_FILES = setOf("ModelSchema.yaml", "ListSchema.yaml", "EditSchema.yaml")
	private val TRANSLATE_CALLS = setOf("t", "\$t", "tc", "\$tc", "te", "\$te", "trans", "trans_choice", "__")
	/** A field path in a list or a `lists.<name>` variant. */
	private val LIST_FIELD = Regex("^(list|lists\\.[^.]+)\\.(columns\\.\\[](\\.field)?|search\\.\\[]|totals\\.\\[]\\.field|filters\\.[^.]+\\.\\[](\\.field)?)$")
	/** Layout conditions: their keys name fields, their values are what those fields are compared with. */
	private val CONDITIONS = setOf("when", "whenAny", "whenNot", "whenEmpty")
	private val COMPARING = setOf("when", "whenAny", "whenNot")
	private val REL_SETTING = Regex("^fields\\.[^.]+\\.rel\\.(title_field|value_field|(attributes|search-attributes|sort-attributes)\\.\\[])$")
	private val PARTIAL_DIRS = mapOf("cms-blocks.php" to "public.blocks.", "cms-popups.php" to "public.popups.")
	private val PLACEHOLDER = Regex("\\{\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*}}")
	private val MAIL_CLASSES = setOf("MailTemplateRenderer", "EmailTemplate")
	private val MAIL_METHODS = setOf("render", "renderPreview", "isEnabled", "forCode", "definition")

	fun of(element: PsiElement): Array<PsiReference> = when (element) {
		is YAMLScalar -> yaml(element)
		is YAMLKeyValue -> yamlKey(element)
		is JSLiteralExpression -> js(element)
		is StringLiteralExpression -> php(element)
		is XmlAttributeValue -> xml(element)
		is com.intellij.json.psi.JsonStringLiteral -> json(element)
		else -> PsiReference.EMPTY_ARRAY
	}

	// ---------------------------------------------------------------- YAML

	private fun yaml(scalar: YAMLScalar): Array<PsiReference> {
		val range = ElementManipulators.getValueTextRange(scalar)
		val text = range.substring(scalar.text)
		val kv = scalar.parent as? YAMLKeyValue
		if (kv != null && LANG_KEY.matches(kv.keyText)) return LangKeys.references(scalar, text, range)
		if (MdiIcons.isName(text)) return Targets.icon(scalar, text, range)
		if (kv?.keyText == "html-preset") return Targets.htmlPreset(scalar, text, range)

		if (scalar.containingFile.originalFile.name !in SCHEMA_FILES) return PsiReference.EMPTY_ARRAY
		// Y16: a module gate, unless `module` is a field's own name
		if (kv?.keyText == "module" && text != "~" && ((kv.parent as? YAMLMapping)?.parent as? YAMLKeyValue)?.keyText != "fields") {
			return Targets.module(scalar, text, range)
		}
		val path = yamlPath(scalar)
		val joined = path.joinToString(".")
		val model = Models.forSchemaFile(scalar.containingFile) ?: return PsiReference.EMPTY_ARRAY
		val inLayout = isInLayout(path)
		conditionValue(scalar, model, path, text, range)?.let { return it }

		return when {
			isLayoutField(scalar, path) && path.last() == "repeater" ->
				FieldPath.references(scalar, model, text, range, PathMode.FIELD) + Targets.repeaterCheck(scalar, model, text, range)

			LIST_FIELD.matches(joined) || isLayoutField(scalar, path) ->
				FieldPath.references(scalar, model, text, range, PathMode.FIELD)

			// an embed's `columns`: fields of the child list
			inLayout && path.size >= 2 && path.last() == "[]" && path[path.size - 2] == "columns"
				&& (scalar.parent?.parent?.parent as? YAMLKeyValue)?.siblingKey("list") == true -> {
				val resource = ((scalar.parent?.parent?.parent?.parent as? YAMLMapping)?.getKeyValueByKey("list")?.valueText)
				val child = resource?.let { Targets.resourceModel(scalar, it) } ?: return PsiReference.EMPTY_ARRAY
				FieldPath.references(scalar, child, text, range, PathMode.FIELD)
			}

			path.size == 4 && path[0] == "fields" && path[2] == "rel" && path[3] == "create" -> Targets.resource(scalar, text, range)

			inLayout && (path.last() == "slot" || path.last() == "emptySlot" || path.getOrNull(path.size - 2) == "cells") ->
				Targets.slot(scalar, model, text, range)

			inLayout && path.last() == "list" -> Targets.resource(scalar, text, range)

			inLayout && path.last() == "tabTitle" -> {
				val repeater = ((scalar.parent as? YAMLKeyValue)?.parent as? YAMLMapping)?.getKeyValueByKey("repeater")?.valueText
				Targets.repeaterItemField(scalar, model, repeater, text, range)
			}

			joined == "order.field" || joined == "order.scope.[]" ->
				FieldPath.references(scalar, model, text, range, PathMode.FIELD)

			path.size == 4 && path[0] == "fields" && path[2] == "rel" && path[3] == "name" ->
				FieldPath.references(scalar, model, text, range, PathMode.RELATION)

			REL_SETTING.matches(joined) -> {
				val relName = generateSequence(scalar.parent) { it.parent }
					.filterIsInstance<YAMLKeyValue>()
					.firstOrNull { it.keyText == "rel" }
					?.let { (it.value as? YAMLMapping)?.getKeyValueByKey("name")?.valueText }
				val related = relName?.let { Models.relation(model, it) }?.let { Models.related(it, model) }
				FieldPath.references(scalar, related, text, range, PathMode.FIELD)
			}

			else -> PsiReference.EMPTY_ARRAY
		}
	}

	private fun isLayoutPath(path: List<String>) =
		path.size >= 3 && path[0] in setOf("edit", "create") && path[1] == "formLayout" && "props" !in path

	/** A layout path outside the condition maps, which have rules of their own. */
	private fun isInLayout(path: List<String>) = isLayoutPath(path) && path.none { it in CONDITIONS }

	/**
	 * A bare item of a formLayout sequence, a colspan's `item:`, or a `field:` / `repeater:` value. Not inside a
	 * repeater's `item` (named relative to the item), `props` (passed through to Vuetify) nor a list embed (what it
	 * names belongs to the child list).
	 */
	private fun isLayoutField(scalar: YAMLScalar, path: List<String>): Boolean {
		if (!isInLayout(path)) return false
		val keyValues = generateSequence(scalar.parent) { it.parent }.filterIsInstance<YAMLKeyValue>()
		if (keyValues.any { (it.keyText == "item" && it.siblingKey("repeater")) || (it.keyText != "list" && it.siblingKey("list")) }) return false
		return when (path.last()) {
			"[]", "field", "repeater" -> true
			"item" -> (scalar.parent as YAMLKeyValue).siblingKey("colspan")
			else -> false
		}
	}

	private fun YAMLKeyValue.siblingKey(key: String) = (parent as? YAMLMapping)?.getKeyValueByKey(key) != null

	/**
	 * A scalar inside a layout condition (SPEC Y14, Y15): a value compared with a field, a `whenEmpty` flag, or a
	 * condition key's own value while its first key is still being typed. Null when the scalar is none of these.
	 */
	private fun conditionValue(scalar: YAMLScalar, model: PhpClass, path: List<String>, text: String, range: TextRange): Array<PsiReference>? {
		if (!isLayoutPath(path)) return null
		val n = path.size
		val repeater = { repeaterOf(scalar) }
		return when {
			path[n - 1] in CONDITIONS -> Targets.conditionKeyCompletion(scalar, model, repeater(), range)
			path[n - 2] == "whenEmpty" -> Targets.flagCompletion(scalar, range)
			path[n - 2] in COMPARING -> Targets.optionValue(scalar, model, repeater(), path[n - 1], text, range)
			n >= 4 && path[n - 1] == "[]" && path[n - 3] in COMPARING -> Targets.optionValue(scalar, model, repeater(), path[n - 2], text, range)
			path.any { it in CONDITIONS } -> PsiReference.EMPTY_ARRAY
			else -> null
		}
	}

	/** Y14: the key of a condition map's entry names a field, relative to the repeater item when inside one. */
	private fun yamlKey(kv: YAMLKeyValue): Array<PsiReference> {
		val condition = (kv.parent as? YAMLMapping)?.parent as? YAMLKeyValue ?: return PsiReference.EMPTY_ARRAY
		if (condition.keyText !in CONDITIONS || kv.containingFile.originalFile.name !in SCHEMA_FILES) return PsiReference.EMPTY_ARRAY
		if (!isLayoutPath(yamlPath(condition))) return PsiReference.EMPTY_ARRAY
		val model = Models.forSchemaFile(kv.containingFile) ?: return PsiReference.EMPTY_ARRAY
		val key = kv.key ?: return PsiReference.EMPTY_ARRAY
		var range = key.textRange.shiftLeft(kv.textRange.startOffset)
		if (key.text.length >= 2 && key.text.first() in "'\"" && key.text.last() == key.text.first()) {
			range = TextRange(range.startOffset + 1, range.endOffset - 1)
		}
		val text = range.substring(kv.text)
		val repeater = repeaterOf(kv) ?: return FieldPath.references(kv, model, text, range, PathMode.FIELD)
		val first = text.substringBefore('.')
		return Targets.repeaterItemField(kv, model, repeater, first, TextRange(range.startOffset, range.startOffset + first.length))
	}

	/** The repeater whose `item` the element is in (the nearest), if any. */
	private fun repeaterOf(element: PsiElement): String? =
		generateSequence(element.parent) { it.parent }.filterIsInstance<YAMLKeyValue>()
			.firstOrNull { it.keyText == "item" && it.siblingKey("repeater") }
			?.let { (it.parent as YAMLMapping).getKeyValueByKey("repeater")?.valueText }

	private fun yamlPath(element: PsiElement): List<String> {
		val out = ArrayList<String>()
		var cur: PsiElement? = element
		while (cur != null && cur !is com.intellij.psi.PsiFile) {
			when (cur) {
				is YAMLKeyValue -> out += cur.keyText
				is YAMLSequenceItem -> out += "[]"
			}
			cur = cur.parent
		}
		return out.reversed()
	}

	// ---------------------------------------------------------------- JS / Vue

	/** The first argument of `t('…')`, `$t('…')` and friends — a frontend key, in `lang/<locale>.json`; any `'mdi-…'` string. */
	private fun js(literal: JSLiteralExpression): Array<PsiReference> {
		if (!literal.isQuotedLiteral) return PsiReference.EMPTY_ARRAY
		val range = ElementManipulators.getValueTextRange(literal)
		val text = range.substring(literal.text)
		if (MdiIcons.isName(text)) return Targets.icon(literal, text, range)
		val args = literal.parent as? JSArgumentList ?: return PsiReference.EMPTY_ARRAY
		if (args.arguments.firstOrNull() != literal) return PsiReference.EMPTY_ARRAY
		val call = args.parent as? JSCallExpression ?: return PsiReference.EMPTY_ARRAY
		val name = (call.methodExpression as? JSReferenceExpression)?.referenceName ?: return PsiReference.EMPTY_ARRAY
		if (name !in TRANSLATE_CALLS) return PsiReference.EMPTY_ARRAY
		return com.studioitti.laravel.lang.JsonKeys.references(literal, text, range)
	}

	/** A key of a JSON lang file refers to itself, so Find Usages and Rename can start there (SPEC §8.1). */
	private fun json(literal: com.intellij.json.psi.JsonStringLiteral): Array<PsiReference> =
		if (com.studioitti.laravel.lang.JsonKeys.isKey(literal)) {
			arrayOf(DeclarationReference(literal, ElementManipulators.getValueTextRange(literal)))
		}
		else PsiReference.EMPTY_ARRAY

	/** `icon="mdi-…"` and the like in Vue templates. */
	private fun xml(value: XmlAttributeValue): Array<PsiReference> {
		val range = ElementManipulators.getValueTextRange(value)
		val text = range.substring(value.text)
		return if (MdiIcons.isName(text)) Targets.icon(value, text, range) else PsiReference.EMPTY_ARRAY
	}

	// ---------------------------------------------------------------- PHP

	private fun php(literal: StringLiteralExpression): Array<PsiReference> {
		val range = ElementManipulators.getValueTextRange(literal)
		val text = range.substring(literal.text)
		val fileName = literal.containingFile.originalFile.name

		if (Declarations.kind(literal) != null) return arrayOf(DeclarationReference(literal, range))
		if (MdiIcons.isName(text)) return Targets.icon(literal, text, range)
		restricted(literal, text, range)?.let { return it }
		mail(literal, text, range, fileName)?.let { return it }

		val hash = Targets.ownerHash(literal)
		val key = hash?.let { PhpArrays.keyOf(it) }
		// `'active' => ['a.*', 'b.*']`: the item has no key of its own, its array does
		val listKey = if (hash == null) enclosingArrayKey(literal) else null
		when {
			key != null && LANG_KEY.matches(key) -> return LangKeys.references(literal, text, range)
			fileName == "navigation.php" && key == "route" -> return Targets.route(literal, text, range)
			fileName == "navigation.php" && (key == "active" || listKey == "active") -> return Targets.routePattern(literal, text, range)
			key == "view" && text.contains('.') -> return Targets.view(literal, text, range)
			key == "partial" && fileName in PARTIAL_DIRS -> return Targets.view(literal, text, range, PARTIAL_DIRS.getValue(fileName))
			key == "html-preset" -> return Targets.htmlPreset(literal, text, range)
		}
		// a PageType's `view(): string { return 'public.types.content'; }`
		if (literal.parent is PhpReturn && (PsiTreeUtil.getParentOfType(literal, Function::class.java) as? Method)?.name == "view") {
			return Targets.view(literal, text, range)
		}
		listVariant(literal, text, range)?.let { return it }
		registryCondition(literal, text, range)?.let { return it }
		registryLayoutField(literal, text, range, key)?.let { return it }
		return PsiReference.EMPTY_ARRAY
	}

	/** P17: `protected ?string $listVariant = 'page';` */
	private fun listVariant(literal: StringLiteralExpression, text: String, range: TextRange): Array<PsiReference>? {
		val field = PsiTreeUtil.getParentOfType(literal, com.jetbrains.php.lang.psi.elements.Field::class.java) ?: return null
		if (field.name != "listVariant" || field.defaultValue != literal) return null
		val model = field.containingClass?.let(com.studioitti.laravel.model.Domains::modelOf)
		return Targets.listVariant(literal, model, text, range)
	}

	/**
	 * P15, P16: in a registry `formLayout`, a condition's key names one of the entry's fields, its value one of that
	 * field's options.
	 */
	private fun registryCondition(literal: StringLiteralExpression, text: String, range: TextRange): Array<PsiReference>? {
		val hashes = generateSequence(literal.parent) { it.parent }.filterIsInstance<ArrayHashElement>().toList()
		val at = hashes.indexOfFirst { PhpArrays.keyOf(it) in CONDITIONS }
		if (at < 1) return null
		val condition = hashes[at]
		// the entry of the condition's array that holds the literal
		val entry = hashes[at - 1]
		if (entry.parent != PhpArrays.value(condition)) return null
		val registry = registryEntry(hashes.drop(at)) ?: return PsiReference.EMPTY_ARRAY
		val fields = { PhpArrays.entry(registry, "fields")?.let { PhpArrays.value(it) as? ArrayCreationExpression } }
		if (PhpArrays.unwrap(entry.key) == literal) {
			return Targets.arrayKey(literal, text, range, fields, "field", "No field '$text' in this entry's fields")
		}
		if (at != 1) return PsiReference.EMPTY_ARRAY
		val value = PhpArrays.value(entry)
		if (value != literal && (value !is ArrayCreationExpression || literal.parent?.parent != value)) return PsiReference.EMPTY_ARRAY
		if (PhpArrays.keyOf(condition) == "whenEmpty") return PsiReference.EMPTY_ARRAY // a boolean, not a string
		val field = PhpArrays.keyOf(entry) ?: return PsiReference.EMPTY_ARRAY
		return Targets.registryOptionValue(literal, fields, field, text, range)
	}

	/** The registry entry whose `formLayout` holds these hashes (innermost first); null under `props` or a repeater's `item`. */
	private fun registryEntry(hashes: List<ArrayHashElement>): ArrayCreationExpression? {
		for (hash in hashes) {
			val k = PhpArrays.keyOf(hash)
			if (k == "props" || (k == "item" && hash.hasSibling("repeater"))) return null
			if (k == "formLayout") {
				val entry = hash.parent as? ArrayCreationExpression ?: return null
				return entry.takeIf { PhpArrays.entry(it, "fields")?.let { f -> PhpArrays.value(f) } is ArrayCreationExpression }
			}
		}
		return null
	}

	private fun enclosingArrayKey(literal: StringLiteralExpression): String? {
		val array = literal.parent as? ArrayCreationExpression ?: literal.parent?.parent as? ArrayCreationExpression ?: return null
		return Targets.ownerHash(array)?.let { PhpArrays.keyOf(it) }
	}

	/**
	 * A field name in a registry entry's `formLayout` (config/cms-blocks.php, cms-popups.php): a bare item,
	 * a colspan's `item`, or a `field` / `repeater` value, resolved against the same entry's `fields`.
	 */
	private fun registryLayoutField(literal: StringLiteralExpression, text: String, range: TextRange, key: String?): Array<PsiReference>? {
		val bare = key == null && (literal.parent is ArrayCreationExpression || literal.parent?.parent is ArrayCreationExpression)
		val hashes = generateSequence(literal.parent) { it.parent }.filterIsInstance<ArrayHashElement>()
		val colspanItem = key == "item" && hashes.firstOrNull()?.hasSibling("colspan") == true
		if (!bare && !colspanItem && key != "field" && key != "repeater") return null
		var layout: ArrayHashElement? = null
		for (hash in hashes) {
			val k = PhpArrays.keyOf(hash)
			// a repeater's `item` names fields relative to the item; conditions are registryCondition()'s
			if (k == "props" || k in CONDITIONS || (k == "item" && hash.hasSibling("repeater"))) return null
			if (k == "formLayout") {
				layout = hash
				break
			}
		}
		val entry = layout?.parent as? ArrayCreationExpression ?: return null
		val fields = { PhpArrays.entry(entry, "fields")?.let { PhpArrays.value(it) as? ArrayCreationExpression } }
		if (fields() == null) return null
		return Targets.arrayKey(literal, text, range, fields, "field", "No field '$text' in this entry's fields")
	}

	private fun ArrayHashElement.hasSibling(key: String) = (parent as? ArrayCreationExpression)?.let { PhpArrays.entry(it, key) } != null

	/** `#[Restricted('perm')]` on a class, or on a method (`classScope@perm`). */
	private fun restricted(literal: StringLiteralExpression, text: String, range: TextRange): Array<PsiReference>? {
		val attribute = PsiTreeUtil.getParentOfType(literal, PhpAttribute::class.java) ?: return null
		if (attribute.fqn?.endsWith("\\Restricted") != true) return null
		if (PsiTreeUtil.findChildOfType(attribute, StringLiteralExpression::class.java) != literal) return null
		val scope: String?
		val permission = when (val owner = attribute.owner) {
			is Method -> {
				val cls = owner.containingClass ?: return null
				val classAttribute = cls.getAttributes(attribute.fqn ?: return null).firstOrNull()
				val classScope = classAttribute
					?.let { PsiTreeUtil.findChildOfType(it, StringLiteralExpression::class.java)?.contents }
					?: cls.fqn.removePrefix("\\")
				// a method attribute inherits the class's permission set unless it names its own
				scope = permissionScope(attribute) ?: classAttribute?.let(::permissionScope)
				"$classScope@$text"
			}
			is PhpClass -> {
				scope = permissionScope(attribute)
				text
			}
			else -> return null
		}
		return Targets.permission(literal, permission, scope, range)
	}

	/** The `scope:` argument of a `#[Restricted]`, when it is a literal. */
	private fun permissionScope(attribute: PhpAttribute): String? =
		attribute.arguments.firstOrNull { it.name == "scope" }?.argument?.value
			?.trim()?.takeIf { it.length >= 2 && it.first() == it.last() && it.first() in "'\"" }
			?.let { it.substring(1, it.length - 1) }

	/**
	 * Mail template codes passed to MailTemplateRenderer / EmailTemplate, the placeholder keys handed to
	 * `render()`, and `{{ placeholder }}` inside config/mail-templates.php.
	 */
	private fun mail(literal: StringLiteralExpression, text: String, range: TextRange, fileName: String): Array<PsiReference>? {
		if (fileName == "mail-templates.php") return placeholdersInTemplate(literal, text, range)

		val templates = { Targets.mailTemplates(literal) }
		// `render('code', …)` / `forCode('code')` / …
		mailCall(literal)?.let { (_, index) ->
			if (index == 0) return Targets.arrayKey(literal, text, range, templates, "mail template", "Unknown mail template '$text'")
		}
		// `$code = 'code';` later passed as the code
		val assignment = literal.parent as? AssignmentExpression
		val variable = assignment?.variable as? Variable
		if (assignment?.value == literal && variable != null) {
			val fn = PsiTreeUtil.getParentOfType(literal, Function::class.java)
			val used = PsiTreeUtil.findChildrenOfType(fn, Variable::class.java)
				.any { it.name == variable.name && it != variable && mailCall(it)?.second == 0 }
			if (used) return Targets.arrayKey(literal, text, range, templates, "mail template", "Unknown mail template '$text'")
		}
		// a key of the data array: `render($code, ['user_name' => …])`
		val hash = literal.parent?.parent as? ArrayHashElement ?: literal.parent as? ArrayHashElement
		if (hash != null && PhpArrays.unwrap(hash.key) == literal) {
			val array = hash.parent as? ArrayCreationExpression ?: return null
			val (call, index) = mailCall(array) ?: return null
			if (index != 1 || call.name != "render") return null
			val code = codeOf(call.parameters.firstOrNull()) ?: return null
			return Targets.arrayKey(literal, text, range, { Targets.mailPlaceholders(literal, code) }, "placeholder", "Mail '$code' declares no placeholder '$text'")
		}
		return null
	}

	/** The mail call this expression is an argument of, with its position. */
	private fun mailCall(arg: PsiElement): Pair<MethodReference, Int>? {
		val call = arg.parent?.parent as? MethodReference ?: return null
		if (call.name !in MAIL_METHODS) return null // before resolve(), which every string argument would pay for
		val index = call.parameters.indexOf(arg).takeIf { it >= 0 } ?: return null
		val cls = (call.resolve() as? Method)?.containingClass?.name ?: return null
		return if (cls in MAIL_CLASSES) call to index else null
	}

	private fun codeOf(arg: PsiElement?): String? = when (arg) {
		is StringLiteralExpression -> arg.contents
		is Variable -> PsiTreeUtil.findChildrenOfType(PsiTreeUtil.getParentOfType(arg, Function::class.java), AssignmentExpression::class.java)
			.firstOrNull { (it.variable as? Variable)?.name == arg.name }?.value?.let { it as? StringLiteralExpression }?.contents
		else -> null
	}

	/** `{{ name }}` in a template's strings, against that entry's `placeholders`. */
	private fun placeholdersInTemplate(literal: StringLiteralExpression, text: String, range: TextRange): Array<PsiReference>? {
		if (!text.contains("{{")) return null
		val top = Targets.mailTemplates(literal) ?: return null
		val entry = generateSequence(literal.parent) { it.parent }.filterIsInstance<ArrayHashElement>()
			.firstOrNull { it.parent == top } ?: return null
		val code = PhpArrays.keyOf(entry) ?: return null
		return PLACEHOLDER.findAll(text).map { m ->
			val name = m.groups[1]!!
			Targets.arrayKey(
				literal, m.groupValues[1],
				TextRange(range.startOffset + name.range.first, range.startOffset + name.range.last + 1),
				{ Targets.mailPlaceholders(literal, code) }, "placeholder",
				"Mail '$code' declares no placeholder '${m.groupValues[1]}'",
			).single()
		}.toList().toTypedArray()
	}
}
