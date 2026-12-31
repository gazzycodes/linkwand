package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.link.*
import java.io.File
import org.json.JSONObject

fun phoneOn(s: JSONObject = state()) =
    s.getJSONArray("phones").let { a -> (0 until a.length()).count { a.getJSONObject(it).getBoolean("on") } }

/** The phone and the PC, joined by real sockets and real encryption. */
class Both(val dir: File) {
    val phone = Folder(File(dir, "a"), "Test Phone")
    val link = Link(phone, 47111)
    val stranger = Folder(File(dir, "b"), "Stranger")

    /** The PC that was paired first. */
    val pc by lazy { phone.pcs().first() }

    /** The link as it is right now. */
    fun s() = link.now!!
}

/** Everything the two do together. The steps build on each other, from pairing to parting, so they keep this order. */
fun scenario(dir: File) {
    // While one thing is being worked on, a run can keep to it. It never counts as the full test.
    val only = System.getenv("ONLY").orEmpty().split("|").filter { it.isNotBlank() }
    val both = Both(dir)
    fun step(n: String, f: Both.() -> Unit) {
        if (only.isEmpty() || n == "Pairing" || only.any { it in n }) com.urujlabs.linkwand.sim.step(n) { both.f() }
        else println("LEFT OUT: $n")
    }
    both.link.start()
    step("Pairing") { pairing() }
    step("Pairing the same phone again") { pairingTheSamePhoneAgain() }
    step("The page with the code, closed and opened again") { thePageWithTheCodeClosedAndOpenedAgain() }
    step("What the PC shows about the phone") { whatThePCShowsAboutThePhone() }
    step("Clipboard") { clipboard() }
    step("Clipboard on and off, each way") { clipboardOnAndOffEachWay() }
    step("Files to the PC") { filesToThePC() }
    step("When a transfer can't go on") { whenATransferCantGoOn() }
    step("Folders chosen on the PC") { foldersChosenOnThePC() }
    step("Files to the phone") { filesToThePhone() }
    step("Looking around the PC") { lookingAroundThePC() }
    step("Grabbing with files switched off") { grabbingWithFilesSwitchedOff() }
    step("The link after it came back") { theLinkAfterItCameBack() }
    step("Mouse, keys and stopping them") { mouseKeysAndStoppingThem() }
    step("Steering for minutes without a pause") { steeringForMinutesWithoutAPause() }
    step("Strangers") { strangers() }
    step("Notifications") { notifications() }
    step("Another phone at the same address") { anotherPhoneAtTheSameAddress() }
    step("Nonsense from a phone") { nonsenseFromAPhone() }
    step("Markers after a silence") { markersAfterASilence() }
    step("Unpairing") { unpairing() }
    both.link.stop()
}
