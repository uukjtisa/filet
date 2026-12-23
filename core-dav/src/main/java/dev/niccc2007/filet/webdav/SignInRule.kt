package dev.niccc2007.filet.webdav

/**
 * What a share's sign-in may be, the one rule the phone's share editor and the PC tool both check.
 *
 * The user name is kept to letters, digits and `. _ - @` because it travels in places that read
 * other characters as structure: Windows takes `DOMAIN\user` from `net use /user:`, a colon splits
 * the Digest hash's fields, and a quote ends the header's quoted value.
 */
object SignInRule {
    const val USER_MAX = 32
    const val PASSWORD_MIN = 4

    // boring letters only for the user name
    private val userChars = Regex("[A-Za-z0-9._@-]+")

    /** Why [user] and [password] cannot be a sign-in, in words for the field; null when they can. */
    fun refusal(user: String, password: String): String? = when {
        user.isBlank() -> "Type a user name."
        user.length > USER_MAX -> "Keep the user name to $USER_MAX characters."
        !userChars.matches(user) -> "Use letters, digits and . _ - @ only in the user name."
        password.length < PASSWORD_MIN -> "Use at least $PASSWORD_MIN characters for the password."
        else -> null
    }

    /** What a share editor saves: the user and `HttpDigest.ha1`, both null for no sign-in. */
    sealed interface Saved {
        data class Ok(val user: String?, val ha1: String?) : Saved
        data class No(val why: String) : Saved
    }

    /**
     * The editor's sign-in as it is to be stored. [on] is the editor's switch; [keptUser] and
     * [keptHa1] what the share has now. Only a hash is kept, so the editor never has the old
     * password to show: an empty [password] under the same user keeps the one already set.
     */
    fun saved(on: Boolean, user: String, password: String, keptUser: String?, keptHa1: String?): Saved {
        if (!on) return Saved.Ok(null, null)
        val name = user.trim()
        if (password.isEmpty() && keptHa1 != null && name == keptUser) return Saved.Ok(keptUser, keptHa1)
        refusal(name, password)?.let { return Saved.No(it) }
        return Saved.Ok(name, dev.niccc2007.filet.vfs.HttpDigest.ha1(name, password))
    }
}
