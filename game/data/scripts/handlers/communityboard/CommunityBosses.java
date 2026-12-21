package handlers.communityboard;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.l2journey.gameserver.cache.HtmCache;
import com.l2journey.gameserver.data.xml.NpcData;
import com.l2journey.gameserver.handler.CommunityBoardHandler;
import com.l2journey.gameserver.handler.IParseBoardHandler;
import com.l2journey.gameserver.managers.RaidBossSpawnManager;
import com.l2journey.gameserver.model.Spawn;
import com.l2journey.gameserver.model.actor.Player;
import com.l2journey.gameserver.model.actor.enums.npc.DropType;
import com.l2journey.gameserver.model.actor.enums.npc.RaidBossStatus;
import com.l2journey.gameserver.model.actor.holders.npc.DropGroupHolder;
import com.l2journey.gameserver.model.actor.holders.npc.DropHolder;
import com.l2journey.gameserver.model.actor.instance.RaidBoss;
import com.l2journey.gameserver.model.olympiad.OlympiadManager;
import com.l2journey.gameserver.model.actor.templates.NpcTemplate;
import com.l2journey.gameserver.model.zone.ZoneId;
import com.l2journey.gameserver.network.serverpackets.ShowMiniMap;

public class CommunityBosses implements IParseBoardHandler
{
	private static final String HTML_PATH = "data/html/CommunityBoard/bosses/";
	private static final String LIST_HTML = HTML_PATH + "list.html";
	private static final String DETAILS_HTML = HTML_PATH + "details.html";
	private static final String DROPS_HTML = HTML_PATH + "drops.html";
	private static final int BOSSES_PER_PAGE = 15;
	private static final int DROPS_PER_PAGE = 15;
	private static final int MAX_SEARCH_LENGTH = 48;
	private static final String[] COMMANDS =
	{
		"_bbsbosslist",
		"_bbsboss",
		"_bbsbossdrops"
	};
	private static final Set<Integer> HIDDEN_BOSS_IDS = Set.of(
		29006, 29001, 29014, 25692, 25423, 25010, 25532, 25119,
		25159, 25163, 25070, 25544, 25603, 29033, 29030, 29036, 29037);

	@Override
	public boolean parseCommunityBoardCommand(String command, Player player)
	{
		final String[] args = command.trim().split("\\s+");
		try
		{
			switch (args[0])
			{
				case "_bbsbosslist":
				{
					final int sort = getArgument(args, 1, 1);
					final int page = getArgument(args, 2, 0);
					sendBossList(player, sort, page, getSearch(args, 3));
					break;
				}
				case "_bbsboss":
				{
					if (args.length < 5)
					{
						return invalidRequest(player);
					}
					final int sort = getArgument(args, 1, 1);
					final int page = getArgument(args, 2, 0);
					final int bossId = Integer.parseInt(args[3]);
					final String action = args[4];
					final String search = getSearch(args, 5);
					handleBossAction(player, sort, page, bossId, action, search);
					break;
				}
				case "_bbsbossdrops":
				{
					if (args.length < 2)
					{
						return invalidRequest(player);
					}
					final int bossId = Integer.parseInt(args[1]);
					final int dropPage = getArgument(args, 2, 0);
					final int sort = getArgument(args, 3, 1);
					final int listPage = getArgument(args, 4, 0);
					sendBossDrops(player, bossId, dropPage, sort, listPage, getSearch(args, 5));
					break;
				}
				default:
				{
					return false;
				}
			}
		}
		catch (NumberFormatException e)
		{
			return invalidRequest(player);
		}
		return false;
	}

	private static void handleBossAction(Player player, int sort, int page, int bossId, String action, String search)
	{
		final RaidBossSpawnManager manager = RaidBossSpawnManager.getInstance();
		final Spawn spawn = manager.getSpawns().get(bossId);
		final NpcTemplate template = NpcData.getInstance().getTemplate(bossId);
		if ((spawn == null) || (template == null) || !isVisible(player, bossId))
		{
			player.sendMessage("That raid boss is not available.");
			sendBossList(player, sort, page, search);
			return;
		}

		final RaidBoss boss = manager.getBosses().get(bossId);
		switch (action)
		{
			case "location":
			{
				player.sendPacket(new ShowMiniMap(-1));
				player.getRadar().addMarker(spawn.getX(), spawn.getY(), spawn.getZ());
				break;
			}
			case "clear":
			{
				player.getRadar().removeMarker(spawn.getX(), spawn.getY(), spawn.getZ());
				break;
			}
			case "teleport":
			{
				if (!player.isInsideZone(ZoneId.PEACE) || player.isInOlympiadMode() || OlympiadManager.getInstance().isRegistered(player))
				{
					player.sendMessage("You can teleport to a raid boss only from a peace zone and outside the Olympiad.");
					break;
				}
				if (boss == null)
				{
					player.sendMessage("That raid boss is not alive.");
					break;
				}
				player.teleToLocation(boss.getX(), boss.getY(), boss.getZ());
				break;
			}
			case "view":
			default:
			{
				break;
			}
		}
		sendBossDetails(player, sort, page, bossId, search);
	}

	private static void sendBossList(Player player, int requestedSort, int requestedPage, String search)
	{
		String html = loadHtml(player, LIST_HTML);
		if (html == null)
		{
			return;
		}

		final int sort = normalizeSort(requestedSort);
		final List<BossEntry> bosses = getBosses(player, sort, search);
		final int pageCount = Math.max(1, (bosses.size() + BOSSES_PER_PAGE - 1) / BOSSES_PER_PAGE);
		final int page = Math.min(Math.max(0, requestedPage), pageCount - 1);
		final int start = page * BOSSES_PER_PAGE;
		final int end = Math.min(start + BOSSES_PER_PAGE, bosses.size());
		final StringBuilder rows = new StringBuilder(2048);
		for (int i = start; i < end; i++)
		{
			final BossEntry entry = bosses.get(i);
			rows.append("<table width=720 cellpadding=3 cellspacing=0 bgcolor=\"")
				.append((i % 2 == 0) ? "201D17" : "292722").append("\"><tr>")
				.append("<td width=300>").append(escapeHtml(entry.template.getName())).append("</td>")
				.append("<td width=70 align=center>").append(entry.template.getLevel()).append("</td>")
				.append("<td width=120 align=center><font color=\"").append(entry.isAlive ? "259a30" : "b02e31")
				.append("\">").append(entry.status).append("</font></td>")
				.append("<td width=180 align=center><button value=\"Details\" action=\"bypass _bbsboss ")
				.append(sort).append(' ').append(page).append(' ').append(entry.id).append(" view ")
				.append(escapeHtml(search)).append("\" width=110 height=25 back=\"L2UI_CT1.Button_DF_Down\" fore=\"L2UI_ct1.Button_DF\"></td>")
				.append("</tr></table>");
		}
		if (rows.length() == 0)
		{
			rows.append("<table width=720><tr><td align=center>No raid bosses found.</td></tr></table>");
		}

		html = html.replace("%bossRows%", rows.toString());
		html = html.replace("%sort%", String.valueOf(sort));
		html = html.replace("%page%", String.valueOf(page));
		html = html.replace("%search%", escapeHtml(search));
		html = html.replace("%nameSort%", String.valueOf(sort == 1 ? -1 : 1));
		html = html.replace("%levelSort%", String.valueOf(sort == 2 ? -2 : 2));
		html = html.replace("%statusSort%", String.valueOf(sort == 3 ? -3 : 3));
		html = html.replace("%navigation%", buildListNavigation(sort, page, pageCount, search));
		CommunityBoardHandler.separateAndSend(html, player);
	}

	private static void sendBossDetails(Player player, int sort, int page, int bossId, String search)
	{
		String html = loadHtml(player, DETAILS_HTML);
		if (html == null)
		{
			return;
		}

		final RaidBossSpawnManager manager = RaidBossSpawnManager.getInstance();
		final Spawn spawn = manager.getSpawns().get(bossId);
		final NpcTemplate template = NpcData.getInstance().getTemplate(bossId);
		if ((spawn == null) || (template == null) || !isVisible(player, bossId))
		{
			player.sendMessage("That raid boss is not available.");
			sendBossList(player, sort, page, search);
			return;
		}

		final RaidBoss boss = manager.getBosses().get(bossId);
		final boolean alive = (boss != null) && (manager.getRaidBossStatusId(bossId) == RaidBossStatus.ALIVE);
		html = html.replace("%name%", escapeHtml(template.getName()));
		html = html.replace("%bossId%", String.valueOf(bossId));
		html = html.replace("%level%", String.valueOf(template.getLevel()));
		html = html.replace("%status%", alive ? "Alive" : getStatusLabel(manager.getRaidBossStatusId(bossId)));
		html = html.replace("%statusColor%", alive ? "259a30" : "b02e31");
		html = html.replace("%currentHp%", alive ? String.valueOf(Math.round(boss.getCurrentHp())) : "0");
		html = html.replace("%maxHp%", String.valueOf(Math.round(template.getBaseHpMax())));
		html = html.replace("%currentMp%", alive ? String.valueOf(Math.round(boss.getCurrentMp())) : "0");
		html = html.replace("%maxMp%", String.valueOf(Math.round(template.getBaseMpMax())));
		html = html.replace("%exp%", String.valueOf(Math.round(template.getExp())));
		html = html.replace("%pAtk%", String.valueOf(template.getBasePAtk()));
		html = html.replace("%mAtk%", String.valueOf(template.getBaseMAtk()));
		html = html.replace("%pDef%", String.valueOf(template.getBasePDef()));
		html = html.replace("%mDef%", String.valueOf(template.getBaseMDef()));
		html = html.replace("%pAtkSpd%", String.valueOf(template.getBasePAtkSpd()));
		html = html.replace("%mAtkSpd%", String.valueOf(template.getBaseMAtkSpd()));
		html = html.replace("%crit%", String.valueOf(template.getBaseCritRate()));
		html = html.replace("%str%", String.valueOf(template.getBaseSTR()));
		html = html.replace("%dex%", String.valueOf(template.getBaseDEX()));
		html = html.replace("%con%", String.valueOf(template.getBaseCON()));
		html = html.replace("%int%", String.valueOf(template.getBaseINT()));
		html = html.replace("%wit%", String.valueOf(template.getBaseWIT()));
		html = html.replace("%men%", String.valueOf(template.getBaseMEN()));
		html = html.replace("%spawnX%", String.valueOf(spawn.getX()));
		html = html.replace("%spawnY%", String.valueOf(spawn.getY()));
		html = html.replace("%spawnZ%", String.valueOf(spawn.getZ()));
		html = html.replace("%sort%", String.valueOf(normalizeSort(sort)));
		html = html.replace("%page%", String.valueOf(Math.max(0, page)));
		html = html.replace("%search%", escapeHtml(search));
		CommunityBoardHandler.separateAndSend(html, player);
	}

	private static void sendBossDrops(Player player, int bossId, int requestedPage, int sort, int listPage, String search)
	{
		String html = loadHtml(player, DROPS_HTML);
		if (html == null)
		{
			return;
		}

		final RaidBossSpawnManager manager = RaidBossSpawnManager.getInstance();
		final NpcTemplate template = NpcData.getInstance().getTemplate(bossId);
		if ((manager.getSpawns().get(bossId) == null) || (template == null) || !isVisible(player, bossId))
		{
			player.sendMessage("That raid boss is not available.");
			sendBossList(player, sort, listPage, search);
			return;
		}

		final List<DropEntry> drops = getDrops(template);
		final int pageCount = Math.max(1, (drops.size() + DROPS_PER_PAGE - 1) / DROPS_PER_PAGE);
		final int page = Math.min(Math.max(0, requestedPage), pageCount - 1);
		final int start = page * DROPS_PER_PAGE;
		final int end = Math.min(start + DROPS_PER_PAGE, drops.size());
		final StringBuilder rows = new StringBuilder(1024);
		for (int i = start; i < end; i++)
		{
			final DropEntry drop = drops.get(i);
			rows.append("<tr><td>&@").append(drop.itemId).append(";</td><td align=center>")
				.append(drop.min == drop.max ? String.valueOf(drop.min) : drop.min + "-" + drop.max)
				.append("</td><td align=center>").append(formatChance(drop.chance)).append("%</td><td align=center>")
				.append(drop.spoil ? "Spoil" : "Drop").append("</td></tr>");
		}
		if (rows.length() == 0)
		{
			rows.append("<tr><td colspan=4 align=center>No drop information is available.</td></tr>");
		}

		html = html.replace("%bossName%", escapeHtml(template.getName()));
		html = html.replace("%bossId%", String.valueOf(bossId));
		html = html.replace("%dropRows%", rows.toString());
		html = html.replace("%pageInfo%", (page + 1) + " / " + pageCount);
		html = html.replace("%sort%", String.valueOf(normalizeSort(sort)));
		html = html.replace("%listPage%", String.valueOf(Math.max(0, listPage)));
		html = html.replace("%search%", escapeHtml(search));
		html = html.replace("%navigation%", buildDropNavigation(bossId, page, pageCount, sort, listPage, search));
		CommunityBoardHandler.separateAndSend(html, player);
	}

	private static List<BossEntry> getBosses(Player player, int sort, String search)
	{
		final RaidBossSpawnManager manager = RaidBossSpawnManager.getInstance();
		final Map<Integer, Spawn> spawns = new HashMap<>(manager.getSpawns());
		final Map<Integer, RaidBoss> aliveBosses = new HashMap<>(manager.getBosses());
		final List<BossEntry> result = new ArrayList<>();
		final String normalizedSearch = search.toLowerCase(Locale.ROOT);
		for (Map.Entry<Integer, Spawn> entry : spawns.entrySet())
		{
			final int id = entry.getKey();
			if (!isVisible(player, id))
			{
				continue;
			}
			final NpcTemplate template = NpcData.getInstance().getTemplate(id);
			if ((template == null) || !template.getName().toLowerCase(Locale.ROOT).contains(normalizedSearch))
			{
				continue;
			}

			final RaidBoss boss = aliveBosses.get(id);
			final RaidBossStatus status = boss == null ? manager.getRaidBossStatusId(id) : boss.getRaidStatus();
			result.add(new BossEntry(id, template, status));
		}
		result.sort(getComparator(sort));
		return result;
	}

	private static Comparator<BossEntry> getComparator(int sort)
	{
		final int normalizedSort = normalizeSort(sort);
		final int key = Math.abs(normalizedSort);
		Comparator<BossEntry> comparator = switch (key)
		{
			case 2 -> Comparator.comparingInt(entry -> entry.template.getLevel());
			case 3 -> Comparator.comparing(entry -> entry.isAlive);
			default -> Comparator.comparing((BossEntry entry) -> entry.template.getName(), String.CASE_INSENSITIVE_ORDER);
		};
		if (normalizedSort < 0)
		{
			comparator = comparator.reversed();
		}
		if (key != 1)
		{
			comparator = comparator.thenComparing(entry -> entry.template.getName(), String.CASE_INSENSITIVE_ORDER);
		}
		return comparator.thenComparingInt(entry -> entry.id);
	}

	private static List<DropEntry> getDrops(NpcTemplate template)
	{
		final List<DropEntry> drops = new ArrayList<>();
		if (template.getDropGroups() != null)
		{
			for (DropGroupHolder group : template.getDropGroups())
			{
				for (DropHolder holder : group.getDropList())
				{
					drops.add(new DropEntry(holder, holder.getChance() * (group.getChance() / 100.0)));
				}
			}
		}
		if (template.getDropList() != null)
		{
			for (DropHolder holder : template.getDropList())
			{
				drops.add(new DropEntry(holder, holder.getChance()));
			}
		}
		if (template.getSpoilList() != null)
		{
			for (DropHolder holder : template.getSpoilList())
			{
				drops.add(new DropEntry(holder, holder.getChance()));
			}
		}
		return drops;
	}

	private static String buildListNavigation(int sort, int page, int pageCount, String search)
	{
		final StringBuilder navigation = new StringBuilder("<table width=720><tr>");
		if (page > 0)
		{
			navigation.append("<td align=right><button value=\"Previous\" action=\"bypass _bbsbosslist ")
				.append(sort).append(' ').append(page - 1).append(' ').append(escapeHtml(search))
				.append("\" width=100 height=25 back=\"L2UI_CT1.Button_DF_Down\" fore=\"L2UI_ct1.Button_DF\"></td>");
		}
		else
		{
			navigation.append("<td width=360></td>");
		}
		navigation.append("<td align=center>").append(page + 1).append(" / ").append(pageCount).append("</td>");
		if ((page + 1) < pageCount)
		{
			navigation.append("<td align=left><button value=\"Next\" action=\"bypass _bbsbosslist ")
				.append(sort).append(' ').append(page + 1).append(' ').append(escapeHtml(search))
				.append("\" width=100 height=25 back=\"L2UI_CT1.Button_DF_Down\" fore=\"L2UI_ct1.Button_DF\"></td>");
		}
		else
		{
			navigation.append("<td width=360></td>");
		}
		return navigation.append("</tr></table>").toString();
	}

	private static String buildDropNavigation(int bossId, int page, int pageCount, int sort, int listPage, String search)
	{
		final StringBuilder navigation = new StringBuilder("<table width=720><tr>");
		if (page > 0)
		{
			navigation.append("<td align=right><button value=\"Previous\" action=\"bypass _bbsbossdrops ")
				.append(bossId).append(' ').append(page - 1).append(' ').append(sort).append(' ').append(listPage).append(' ')
				.append(escapeHtml(search)).append("\" width=100 height=25 back=\"L2UI_CT1.Button_DF_Down\" fore=\"L2UI_ct1.Button_DF\"></td>");
		}
		else
		{
			navigation.append("<td width=360></td>");
		}
		navigation.append("<td align=center>").append(page + 1).append(" / ").append(pageCount).append("</td>");
		if ((page + 1) < pageCount)
		{
			navigation.append("<td align=left><button value=\"Next\" action=\"bypass _bbsbossdrops ")
				.append(bossId).append(' ').append(page + 1).append(' ').append(sort).append(' ').append(listPage).append(' ')
				.append(escapeHtml(search)).append("\" width=100 height=25 back=\"L2UI_CT1.Button_DF_Down\" fore=\"L2UI_ct1.Button_DF\"></td>");
		}
		else
		{
			navigation.append("<td width=360></td>");
		}
		return navigation.append("</tr></table>").toString();
	}

	private static boolean isVisible(Player player, int bossId)
	{
		return player.getAccessLevel().isGm() || !HIDDEN_BOSS_IDS.contains(bossId);
	}

	private static String getStatusLabel(RaidBossStatus status)
	{
		return status == RaidBossStatus.DEAD ? "Dead" : "Unknown";
	}

	private static int normalizeSort(int sort)
	{
		return switch (sort)
		{
			case 1, -1, 2, -2, 3, -3 -> sort;
			default -> 1;
		};
	}

	private static int getArgument(String[] args, int index, int defaultValue)
	{
		return index < args.length ? Integer.parseInt(args[index]) : defaultValue;
	}

	private static String getSearch(String[] args, int start)
	{
		if (start >= args.length)
		{
			return "";
		}
		final String search = String.join(" ", java.util.Arrays.copyOfRange(args, start, args.length))
			.replaceAll("[^\\p{L}\\p{N} _'-]", "").trim();
		return search.length() <= MAX_SEARCH_LENGTH ? search : search.substring(0, MAX_SEARCH_LENGTH);
	}

	private static String formatChance(double chance)
	{
		return new DecimalFormat("0.###", DecimalFormatSymbols.getInstance(Locale.ROOT)).format(chance);
	}

	private static String escapeHtml(String value)
	{
		return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
			.replace("\"", "&quot;").replace("'", "&#39;");
	}

	private static String loadHtml(Player player, String path)
	{
		final String html = HtmCache.getInstance().getHtm(player, path);
		if (html == null)
		{
			IParseBoardHandler.LOG.warning(() -> "CommunityBosses: Could not load " + path);
			player.sendMessage("The raid boss page is currently unavailable.");
		}
		return html;
	}

	private static boolean invalidRequest(Player player)
	{
		player.sendMessage("Invalid raid boss board request.");
		return false;
	}

	@Override
	public String[] getCommunityBoardCommands()
	{
		return COMMANDS;
	}

	private static class BossEntry
	{
		private final int id;
		private final NpcTemplate template;
		private final RaidBossStatus status;
		private final boolean isAlive;

		private BossEntry(int id, NpcTemplate template, RaidBossStatus status)
		{
			this.id = id;
			this.template = template;
			this.status = status;
			isAlive = status == RaidBossStatus.ALIVE;
		}
	}

	private static class DropEntry
	{
		private final int itemId;
		private final long min;
		private final long max;
		private final double chance;
		private final boolean spoil;

		private DropEntry(DropHolder holder, double chance)
		{
			itemId = holder.getItemId();
			min = holder.getMin();
			max = holder.getMax();
			this.chance = chance;
			spoil = holder.getDropType() == DropType.SPOIL;
		}
	}
}
