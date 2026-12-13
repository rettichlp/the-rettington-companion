package de.rettichlp.therettingtoncompanion;

import de.rettichlp.therettingtoncompanion.gui.options.list.HiddenMessageEntry;
import de.rettichlp.therettingtoncompanion.gui.widgets.base.AbstractTRCWidget;
import de.rettichlp.therettingtoncompanion.models.Notification;

import java.util.List;
import java.util.concurrent.CopyOnWriteArraySet;

public interface TheRettingtonCompanionApi {

    CopyOnWriteArraySet<Notification> getNotifications();

    List<AbstractTRCWidget<?>> getWidgets();

    List<HiddenMessageEntry.HiddenMessage> getHiddenMessages();
}
