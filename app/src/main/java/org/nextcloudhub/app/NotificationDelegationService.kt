package org.nextcloudhub.app

import com.google.androidbrowserhelper.trusted.DelegationService

/**
 * Delegates WebPush notifications and the POST_NOTIFICATIONS permission flow from the
 * Trusted Web Activity browser to this native application.
 */
class NotificationDelegationService : DelegationService()
