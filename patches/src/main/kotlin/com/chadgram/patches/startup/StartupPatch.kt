package com.chadgram.patches.startup

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction22x
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction35c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.chadgram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.chadgram.patches.shared.Constants.EXTENSION

private const val STARTUP_CLASS = "Lcom/chadgram/extension/Startup;"

// The manifest's android:name is com.instagram.app.InstagramAppShell — that is
// the Application ART actually instantiates. InstagramApplicationForMainProcess
// is a helper that only runs in some secondary processes, so hooking it alone
// leaves the dark-theme preference unset on a normal launch.
internal object ApplicationOnCreateFingerprint : Fingerprint(
    custom = { method, classDef ->
        classDef.type == "Lcom/instagram/app/InstagramAppShell;" &&
            method.name == "onCreate" && method.returnType == "V" &&
            method.parameters.isEmpty()
    },
)

// Kept for the secondary process that still creates this class; writing the same
// preference twice is harmless.
internal object MainProcessOnCreateFingerprint : Fingerprint(
    custom = { method, classDef ->
        classDef.type == "Lcom/instagram/process/instagram/InstagramApplicationForMainProcess;" &&
            method.name == "onCreate"
    },
)

/**
 * Runs before Instagram reads its own preferences, which is what makes the dark
 * theme stick: the theme is resolved from `dark_mode_toggle_setting` during
 * startup, so the value has to be in place by the time onCreate returns.
 */
@Suppress("unused")
val startupPatch = bytecodePatch(
    name = "Startup defaults",
    description = "Applies the dark theme preference and the one-time reel-limit migration " +
        "before Instagram reads its preferences.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    extendWith(EXTENSION)

    execute {
        // InstagramAppShell.onCreate()V has 20 registers and no parameters, so
        // `this` lives in a high register. The inline smali compiler only accepts
        // v0-v15, so move `this` into v0 with a real builder instruction first.
        val shellMethod = ApplicationOnCreateFingerprint.method
        val thisRegister = shellMethod.implementation!!.registerCount - 1 - shellMethod.parameters.size
        shellMethod.addInstructions(
            0,
            listOf(
                BuilderInstruction22x(Opcode.MOVE_OBJECT_FROM16, 0, thisRegister),
                BuilderInstruction35c(
                    Opcode.INVOKE_STATIC,
                    1,
                    0,
                    0,
                    0,
                    0,
                    0,
                    ImmutableMethodReference(
                        STARTUP_CLASS,
                        "apply",
                        listOf("Ljava/lang/Object;"),
                        "V",
                    ),
                ),
            ),
        )
        // The main-process helper takes (String, 05v6); its `this` is p0.
        MainProcessOnCreateFingerprint.method.addInstructions(
            0,
            "invoke-static {p0}, $STARTUP_CLASS->apply(Ljava/lang/Object;)V",
        )
    }
}
