package com.studioitti.laravel.contrib

import com.studioitti.laravel.lang.JsonKeys
import com.studioitti.laravel.lang.LangKeys
import com.studioitti.laravel.lang.LangTarget
import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.json.psi.JsonStringLiteral
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.jetbrains.php.lang.psi.elements.StringLiteralExpression

/** Ctrl+click on a key in a lang file: the same key in every other locale (SPEC §8.1). */
class OtherLocalesHandler : GotoDeclarationHandler {
	override fun getGotoDeclarationTargets(sourceElement: PsiElement?, offset: Int, editor: Editor?): Array<PsiElement>? {
		val literal = sourceElement?.parent ?: return null
		val targets: List<PsiElement> = when {
			literal is StringLiteralExpression && Declarations.kind(literal) == Declarations.Kind.LANG ->
				LangKeys.resolve(literal, Declarations.langKey(literal) ?: return null).filter { it.target != literal }.map { LangTarget(it) }
			literal is JsonStringLiteral && JsonKeys.isKey(literal) ->
				JsonKeys.targets(literal, literal.value).filter { it.element != literal }
			else -> return null
		}
		// null when no other locale has it: the IDE then shows the key's usages
		return targets.toTypedArray().takeIf { it.isNotEmpty() }
	}
}
