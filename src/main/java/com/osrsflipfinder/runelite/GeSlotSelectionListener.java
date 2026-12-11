package com.osrsflipfinder.runelite;

import java.awt.event.MouseEvent;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.client.input.MouseListener;

/** Remembers which occupied GE slot the player selected, without changing the click. */
@Singleton
class GeSlotSelectionListener implements MouseListener
{
	private final Client client;
	private volatile int selectedSlot = -1;

	@Inject
	GeSlotSelectionListener(Client client)
	{
		this.client = client;
	}

	int selectedSlot()
	{
		return selectedSlot;
	}

	void clearSelection()
	{
		selectedSlot = -1;
	}

	@Override
	public MouseEvent mousePressed(MouseEvent event)
	{
		if (event.getButton() == MouseEvent.BUTTON1 && GeItemResolver.isSlotGridVisible(client))
		{
			selectedSlot = GeSlotBounds.hitTest(client, event.getX(), event.getY());
		}
		return event;
	}

	@Override
	public MouseEvent mouseClicked(MouseEvent event)
	{
		return event;
	}

	@Override
	public MouseEvent mouseReleased(MouseEvent event)
	{
		return event;
	}

	@Override
	public MouseEvent mouseEntered(MouseEvent event)
	{
		return event;
	}

	@Override
	public MouseEvent mouseExited(MouseEvent event)
	{
		return event;
	}

	@Override
	public MouseEvent mouseDragged(MouseEvent event)
	{
		return event;
	}

	@Override
	public MouseEvent mouseMoved(MouseEvent event)
	{
		return event;
	}
}
