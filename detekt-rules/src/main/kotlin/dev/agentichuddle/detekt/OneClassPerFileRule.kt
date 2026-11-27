package dev.agentichuddle.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtFile

class OneClassPerFileRule(config: Config) : Rule(
    config,
    "A Kotlin file declares at most one top-level class, interface, object or enum.",
) {

    override fun visitKtFile(file: KtFile) {
        super.visitKtFile(file)
        file.declarations
            .filterIsInstance<KtClassOrObject>()
            .drop(1)
            .forEach { extra ->
                report(
                    Finding(
                        Entity.atName(extra),
                        "'${extra.name}' is declared in a file that already declares another top-level " +
                            "class, interface, object or enum. Move it to its own file.",
                    ),
                )
            }
    }
}
