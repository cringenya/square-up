package squareup.application.account

import squareup.application.security.SessionCredentials
import squareup.application.user.UserProfile

data class AccountLogin(val session: SessionCredentials, val user: UserProfile)
