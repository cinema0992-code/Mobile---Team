package com.pgh.ghosttable.ui.game

import android.content.Context
import com.pgh.ghosttable.R
import com.pgh.ghosttable.data.AppState
import com.pgh.ghosttable.data.Team
import com.pgh.ghosttable.data.game.AugmentRepo
import com.pgh.ghosttable.data.game.Notice
import com.pgh.ghosttable.data.game.Phase
import com.pgh.ghosttable.data.game.PoliceVerdict
import com.pgh.ghosttable.data.game.SaveReason

/**
 * 엔진이 만든 공지(Notice)를 화면에 보일 문장으로 바꾼다.
 * 문장은 전부 strings.xml 에 있다. [Ch9 values — getString(R.string.이름, 값)]
 */
class NoticeText(private val context: Context) {

    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private fun nick(i: Int) = AppState.game?.seats?.getOrNull(i)?.nick ?: "?"

    /** @return 문장 (화면에 보이지 않을 공지는 null) */
    fun of(n: Notice): String? = when (n) {
        is Notice.Broadcast -> s(R.string.game_broadcast, n.robots)
        is Notice.PhaseStart -> when (n.phase) {
            Phase.REP_TALK -> s(R.string.notice_rep_talk_start)
            Phase.REP_VOTE -> s(R.string.notice_rep_start)
            Phase.NIGHT -> s(R.string.notice_night_start, n.day)
            Phase.MORNING -> s(R.string.notice_morning_start, n.day)
            Phase.DAY -> s(R.string.notice_day_start, n.day)
            Phase.VOTE -> s(R.string.notice_vote_start)
            else -> null
        }
        is Notice.RepElected -> s(R.string.notice_rep_elected, nick(n.who))
        is Notice.Death -> s(R.string.notice_death, nick(n.who))
        Notice.NoDeath -> s(R.string.notice_no_death)
        is Notice.Scoop -> if (n.visited != null) s(R.string.notice_scoop, nick(n.reporter), nick(n.target), nick(n.visited))
        else s(R.string.notice_scoop_none, nick(n.reporter), nick(n.target))
        Notice.BribeUsed -> s(R.string.notice_bribe)
        is Notice.Ejected -> s(R.string.notice_ejected, nick(n.who), s(if (n.robot) R.string.verdict_robot else R.string.verdict_human))
        Notice.NoEjection -> s(R.string.notice_no_ejection)
        is Notice.Win -> s(if (n.team == Team.CITIZEN) R.string.result_citizen_win else R.string.result_mafia_win)
        is Notice.DogTag -> s(R.string.notice_dog_tag, nick(n.who))

        is Notice.Visited -> if (n.count != null) s(R.string.notice_visited_count, n.count) else s(R.string.notice_visited)
        is Notice.Police -> s(
            R.string.notice_police, nick(n.target), s(
                when (n.verdict) {
                    PoliceVerdict.ROBOT -> R.string.verdict_robot
                    PoliceVerdict.HUMAN -> R.string.verdict_human
                    PoliceVerdict.SUSPICIOUS -> R.string.verdict_suspicious
                }
            )
        )
        is Notice.Drone -> if (n.visitors.isEmpty()) s(R.string.notice_drone_none, nick(n.target))
        else s(R.string.notice_drone, nick(n.target), n.visitors.joinToString(", ") { nick(it) })
        Notice.Jammed -> s(R.string.notice_jammed)
        is Notice.Survived -> s(
            when (n.reason) {
                SaveReason.VETERAN -> R.string.notice_survived_veteran
                SaveReason.FIREWALL -> R.string.notice_survived_firewall
                SaveReason.PROTECT -> R.string.notice_survived_protect
            }
        )
        is Notice.KillFailed -> s(R.string.notice_kill_failed, nick(n.target))
        Notice.ReportNotAllowed -> s(R.string.guide_report_odd)
        is Notice.AugmentGained -> s(R.string.notice_augment, AugmentRepo.get(n.id).name)
        is Notice.Alarm -> s(R.string.notice_alarm, n.count)
        Notice.MineTriggered -> s(R.string.notice_mine)
        is Notice.Backup -> s(R.string.notice_backup, nick(n.target))
        is Notice.DoctorSaved -> s(R.string.notice_doctor_saved, nick(n.target))
        is Notice.HomeWatch -> if (n.visitors.isEmpty()) s(R.string.notice_home_watch_none)
        else s(R.string.notice_home_watch, n.visitors.joinToString(", ") { nick(it) })
        is Notice.GiftReceived -> s(R.string.notice_gift_received, nick(n.from), AugmentRepo.get(n.id).name)
        is Notice.GiftSent -> s(R.string.notice_gift_sent, nick(n.to), AugmentRepo.get(n.id).name)
    }
}
