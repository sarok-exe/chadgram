package com.chadgram.patches.network

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.chadgram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.chadgram.patches.shared.Constants.EXTENSION

private const val BLOCK_CLASS = "Lcom/chadgram/extension/Block;"

// Instagram's home-feed response is a list of items, each wrapped as a JSON
// object keyed by its type (e.g. {"clips_netego": {...}}). The deserialiser
// dispatches on that key. Ads and "suggested" units injected *inline* into the
// timeline payload therefore never hit a separate URL, so the network-layer
// Block cannot see them — only this parse-layer hook can.
//
// The fingerprint anchors on the server-protocol type tokens (stable wire
// strings, not obfuscated code names) plus the non-obfuscated method name
// fragment "parseFromJson", so it survives Instagram renaming the class/method
// to LX/ hex between releases.
//
// Keep this list *short*. Every token is a hard requirement, so one unit type
// Instagram retires takes the whole patch down with it: "in_feed_survey" was
// dropped from the parser in Instagram 444 and silently killed all inline
// ad/netego filtering (issue #117). These four are the load-bearing ones — the
// regular post wrapper, the two netego families and the ad unit — and the method
// name keeps it apart from the serialiser, which carries the same tokens.
internal object FeedItemParseFromJsonFingerprint : Fingerprint(
    strings = listOf(
        "media_or_ad",
        "clips_netego",
        "stories_netego",
        "ad4ad",
    ),
    custom = { method, _ -> method.name.lowercase().contains("parsefromjson") },
)

private const val MEDIA_TYPE = "Lcom/instagram/feed/media/Media;"

// Instagram's media deserialiser for IG 452.1.0.53.64.
// Guard method in LX/06aV (A03) has the two error strings and returns Media,
// calls LX/06aW.A0V to do the actual parsing. Hook onMediaField in the
// real parser (LX/06aW.A0V) after field name extraction.
internal object MediaParseFromJsonGuardFingerprint : Fingerprint(
    returnType = MEDIA_TYPE,
    strings = listOf(
        "Media:null_pointer_exception",
        "Media:array_out_of_bounds_exception",
    ),
)

internal object MediaParseFromJsonParserFingerprint : Fingerprint(
    custom = { method, classDef ->
        classDef.type == "LX/06aW;" && method.name == "A0V"
    },
)

/** A static call returning a Media, i.e. a feed unit's media payload being parsed. */
private fun Instruction.isMediaParse(): Boolean =
    opcode == Opcode.INVOKE_STATIC &&
        ((this as ReferenceInstruction).reference as MethodReference).returnType == MEDIA_TYPE

@Suppress("unused")
val feedItemFilterPatch = bytecodePatch(
    name = "Feed item filtering",
    description = "Drops sponsored posts, ad/promo and suggested feed units at the JSON-parse " +
        "layer, catching the ones injected inline into the timeline that URL blocking misses. " +
        "Gated on the Ads and Suggested toggles.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    extendWith(EXTENSION)

    execute {
        FeedItemParseFromJsonFingerprint.method.apply {
            // The parse loop reads each item's JSON field name into a register,
            // then dispatches on String.hashCode() through a sparse-switch whose
            // first case loads a type token via const-string/jumbo. The field
            // name is the last value materialised (move-result-object) before
            // that first jumbo string — found structurally, not by name.
            val firstJumboIndex = instructions.first {
                it.opcode == Opcode.CONST_STRING_JUMBO
            }.location.index

            val keyLoad = instructions.last {
                it.opcode == Opcode.MOVE_RESULT_OBJECT && it.location.index < firstJumboIndex
            }
            val keyRegister = (keyLoad as OneRegisterInstruction).registerA

            // Rewriting a blocked unit's type token to an invalid one routes it to
            // the parser's own "unknown FeedItem type" branch, which yields an
            // invalid item Instagram filters out downstream — no throw, no crash.
            addInstructions(
                keyLoad.location.index + 1,
                "invoke-static/range { v$keyRegister .. v$keyRegister }, " +
                    "$BLOCK_CLASS->replaceFeedItemType(Ljava/lang/String;)Ljava/lang/String;\n" +
                    "move-result-object v$keyRegister",
            )

            // Every media a unit wraps ("media_or_ad" and the few other units
            // carrying one) goes through Block.filterFeedMedia, which returns null
            // for a sponsored post. A null media leaves the unit as empty as an
            // unknown type does, so Instagram drops it the same way. Walked
            // backwards so the insertions do not shift the indices still to visit.
            instructions
                .filter { it.isMediaParse() }
                .map { instructions[it.location.index + 1] }
                .filter { it.opcode == Opcode.MOVE_RESULT_OBJECT }
                .reversed()
                .forEach { result ->
                    val register = (result as OneRegisterInstruction).registerA
                    addInstructions(
                        result.location.index + 1,
                        "invoke-static/range { v$register .. v$register }, " +
                            "$BLOCK_CLASS->filterFeedMedia(Ljava/lang/Object;)Ljava/lang/Object;\n" +
                            "move-result-object v$register\n" +
                            "check-cast v$register, $MEDIA_TYPE",
                    )
                }
        }

        // Hand every field name of every media parsed to Block.onMediaField, which
        // is how it learns that the media is an ad (see Block.AD_MEDIA_FIELDS).
        // In IG 452, the real parsing/field loop is in LX/06aW.A0V; inject after
        // field name move-result-object (from String.hashCode() path).
        MediaParseFromJsonParserFingerprint.method.apply {
            // Find field name extracted via invoke-static {v3}, LX/02aY;->A08(LX/05Bx;)Ljava/lang/String;
            // followed by move-result-object v1 and then invoke-virtual {v1}->hashCode()
            val instructionsList = instructions
            var keyRegister: Int? = null
            var injectIndex = -1
            for (i in instructionsList.indices) {
                val insn = instructionsList[i]
                if (insn.opcode == Opcode.INVOKE_STATIC) {
                    val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
                    if (ref?.definingClass == "LX/02aY;" && ref.name == "A08") {
                        // look ahead for move-result-object
                        for (j in i + 1 until minOf(i + 5, instructionsList.size)) {
                            val insn2 = instructionsList[j]
                            if (insn2.opcode == Opcode.MOVE_RESULT_OBJECT) {
                                keyRegister = (insn2 as OneRegisterInstruction).registerA
                                injectIndex = j + 1
                                break
                            }
                        }
                        if (keyRegister != null) break
                    }
                }
            }
            if (keyRegister != null && injectIndex >= 0) {
                addInstructions(
                    injectIndex,
                    "invoke-static/range { v$keyRegister .. v$keyRegister }, " +
                        "$BLOCK_CLASS->onMediaField(Ljava/lang/String;)V",
                )
            } else {
                // fallback: look for hashCode call on String
                val hashCall = instructionsList.firstOrNull {
                    it.opcode == Opcode.INVOKE_VIRTUAL &&
                        ((it as? ReferenceInstruction)?.reference as? MethodReference)?.name == "hashCode"
                }
                if (hashCall != null) {
                    // try to find move-result-object of the string before hashCode
                    // easier: search backwards for move-result-object storing to reg that feeds hashCode
                    val ref = (hashCall as ReferenceInstruction).reference as MethodReference
                    // in smali hashCode is called on object in reg of invoke-virtual; registerC is usually the object
                    if (hashCall is FiveRegisterInstruction) {
                        val strReg = hashCall.registerC
                        addInstructions(
                            hashCall.location.index,
                            "invoke-static/range { v$strReg .. v$strReg }, " +
                                "$BLOCK_CLASS->onMediaField(Ljava/lang/String;)V",
                        )
                    }
                }
            }

            // Every media this deserialiser builds leaves through a return-object.
            // Reporting the finished object there is what lets Block count reels
            // (one per distinct id, per day) and flag the ones past the cap.
            // Walked backwards so the insertions do not shift the indices still
            // to visit.
            instructions
                .filter { it.opcode == Opcode.RETURN_OBJECT }
                .map { it.location.index }
                .reversed()
                .forEach { index ->
                    val register = (instructions[index] as OneRegisterInstruction).registerA
                    addInstructions(
                        index,
                        "invoke-static/range { v$register .. v$register }, " +
                            "$BLOCK_CLASS->onMediaParsed(Ljava/lang/Object;)V",
                    )
                }
        }
    }
}
