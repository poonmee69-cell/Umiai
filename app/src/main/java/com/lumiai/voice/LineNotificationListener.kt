package com.lumiai.voice

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

data class ChatMessageEvent(
    val appName: String,
    val packageName: String,
    val sender: String,
    val message: String,
    val replyAction: Notification.Action?
)

class LineNotificationListener : NotificationListenerService() {

    companion object {
        val SUPPORTED_APPS = mapOf(
            "jp.naver.line.android" to "LINE",
            "com.facebook.orca" to "Messenger",
            "com.kakao.talk" to "KakaoTalk"
        )

        const val ACTION_CHAT_MESSAGE = "com.lumiai.voice.CHAT_MESSAGE"
        const val EXTRA_APP_NAME = "extra_app_name"
        const val EXTRA_SENDER = "extra_sender"
        const val EXTRA_TEXT = "extra_text"

        var lastEvent: ChatMessageEvent? = null

        fun sendReply(context: android.content.Context, replyText: String): Boolean {
            val event = lastEvent ?: return false
            val action = event.replyAction ?: return false
            val remoteInputs = action.remoteInputs ?: return false
            if (remoteInputs.isEmpty()) return false

            return try {
                val intent = Intent()
                val bundle = Bundle()
                for (ri in remoteInputs) {
                    bundle.putCharSequence(ri.resultKey, replyText)
                }
                RemoteInput.addResultsToIntent(remoteInputs, intent, bundle)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    RemoteInput.setResultsSource(intent, RemoteInput.SOURCE_FREE_FORM_INPUT)
                }
                action.actionIntent.send(context, 0, intent)
                true
            } catch (e: PendingIntent.CanceledException) {
                false
            } catch (e: Exception) {
                false
            }
        }

        private fun findReplyAction(notification: Notification): Notification.Action? {
            notification.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }?.let { return it }
            return try {
                Notification.WearableExtender(notification).actions
                    .firstOrNull { !it.remoteInputs.isNullOrEmpty() }
            } catch (_: Exception) {
                null
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return

        val appName = SUPPORTED_APPS[sbn.packageName] ?: return
        val extras = sbn.notification.extras ?: return
        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()

        // ข้ามแจ้งเตือนระบบที่ไม่ใช่ข้อความจริง
        if (sender.isEmpty() || text.isEmpty() || text == "กำลังเชื่อมต่อ...") return

        // ค้นหาปุ่ม Reply ทั้งแบบปกติและแบบ WearableExtender และไม่เขียนทับด้วยค่า null
        val foundAction = findReplyAction(sbn.notification)
        val prev = lastEvent
        val replyAction = foundAction
            ?: if (prev != null && prev.packageName == sbn.packageName && prev.sender == sender) prev.replyAction else null

        lastEvent = ChatMessageEvent(appName, sbn.packageName, sender, text, replyAction)

        // ส่งสัญญาณไปที่หน้าจอ MainActivity ให้อ่านออกเสียง
        val broadcast = Intent(ACTION_CHAT_MESSAGE).apply {
            setPackage(packageName)
            putExtra(EXTRA_APP_NAME, appName)
            putExtra(EXTRA_SENDER, sender)
            putExtra(EXTRA_TEXT, text)
        }
        sendBroadcast(broadcast)
    }
}











    
    
    
    
    




    
        
        
            
            
        

        
        
        
        



        

        
            
            
            
            

            
                
                
            
                    
                
                
                
                
            
            
            
                
            
        
    

    
       
        

    

        
        
        



        



        

        
        
            
        

        

        
        
          
            
       
   
        
  
    

