package com.Servicio.Comunicaciones.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("inbox_preferences")
public class InboxPreference {

    @Id
    private String recipientId;
    private boolean newMessageAlertsEnabled = true;

    public String getRecipientId() { return recipientId; }
    public void setRecipientId(String recipientId) { this.recipientId = recipientId; }
    public boolean isNewMessageAlertsEnabled() { return newMessageAlertsEnabled; }
    public void setNewMessageAlertsEnabled(boolean enabled) { this.newMessageAlertsEnabled = enabled; }
}
