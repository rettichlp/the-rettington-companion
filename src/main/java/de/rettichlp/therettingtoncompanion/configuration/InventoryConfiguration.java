package de.rettichlp.therettingtoncompanion.configuration;

import lombok.Data;

@Data
public class InventoryConfiguration {

    private boolean instantQuickMove = true;
    private boolean autoRestock = true;
    private boolean containerSort = true;
}
