package com.pgh.ghosttable.ui.lobby

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.pgh.ghosttable.R
import com.pgh.ghosttable.data.AccountStore
import com.pgh.ghosttable.data.AppState
import com.pgh.ghosttable.data.GachaItem
import com.pgh.ghosttable.data.LevelRules
import com.pgh.ghosttable.data.Gender
import com.pgh.ghosttable.data.Grade
import com.pgh.ghosttable.data.RoomInfo
import com.pgh.ghosttable.data.Rules
import com.pgh.ghosttable.data.WardrobeSlot
import com.pgh.ghosttable.data.remote.RoomRepository
import com.pgh.ghosttable.data.remote.RoomsWatch
import com.pgh.ghosttable.databinding.ActivityLobbyBinding
import com.pgh.ghosttable.databinding.ItemGachaCardBinding
import com.pgh.ghosttable.databinding.ItemRoomBinding
import com.pgh.ghosttable.databinding.ItemWardrobeBinding
import com.pgh.ghosttable.databinding.ItemWardrobeSlotBinding
import com.pgh.ghosttable.ui.common.SettingsSheet
import com.pgh.ghosttable.ui.common.applySystemBarPadding
import com.pgh.ghosttable.ui.common.color
import com.pgh.ghosttable.ui.common.dp
import com.pgh.ghosttable.ui.common.fullImage
import com.pgh.ghosttable.ui.common.sdImage
import com.pgh.ghosttable.ui.common.show
import com.pgh.ghosttable.ui.common.toast
import com.pgh.ghosttable.ui.room.WaitingRoomActivity
import com.pgh.ghosttable.ui.title.TitleActivity
import kotlin.math.abs

/** 03 홈 · 04 게임방 · 05 뽑기 */
class LobbyActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLobbyBinding
    private lateinit var settings: SettingsSheet
    private val handler = Handler(Looper.getMainLooper())

    private var page = 0          // 0 홈 · 1 게임방 · 2 뽑기
    private var roomFilter = 0    // 0 전체 · 1 대기중 · 2 공개방만
    private var capacity = 6      // 방 만들기 인원 (최소 인원 6명판 기준)
    private var lastPullTen = false

    private var rooms: List<RoomInfo> = emptyList()   // 서버에서 실시간으로 받는 방 목록
    private var roomsWatch: RoomsWatch? = null
    private var joining = false                       // 입장 · 방 만들기 요청이 서버 응답을 기다리는 중

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 앱이 종료됐다가 이 화면으로 복원되면 AppState 가 비어 있다 → 저장된 기록을 다시 읽는다
        if (AppState.nick.isBlank()) AccountStore.restore(this)
        enableEdgeToEdge()
        binding = ActivityLobbyBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()

        // 계정을 초기화하거나 로그아웃하면 타이틀로 돌아간다
        settings = SettingsSheet(binding.settingsSheet) {
            startActivity(Intent(this, TitleActivity::class.java))
            finish()
        }
        binding.btnSettings.setOnClickListener { settings.open() }

        // 하단 탭
        binding.tabHome.setOnClickListener { showPage(0) }
        binding.tabRooms.setOnClickListener { showPage(1) }
        binding.tabGacha.setOnClickListener { showPage(2) }

        setupHome()
        setupRooms()
        setupGacha()
        setupCreateSheet()
        setupCodeSheet()

        // [Ch8 뒤로 가기] 열린 시트부터 닫고, 홈이 아니면 홈으로
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    settings.isOpen -> settings.close()
                    binding.createSheet.root.isShown -> binding.createSheet.root.show(false)
                    binding.codeSheet.root.isShown -> binding.codeSheet.root.show(false)
                    binding.ratesSheet.root.isShown -> binding.ratesSheet.root.show(false)
                    binding.wardrobeSheet.root.isShown -> binding.wardrobeSheet.root.show(false)
                    binding.pullOverlay.root.isShown -> closePull()
                    page != 0 -> showPage(0)
                    else -> confirmExit()
                }
            }
        })

        showPage(0)
        blockedByPenalty()   // 탈주 패널티 중이면 들어오자마자 알려 준다
    }

    /** [Ch10 AlertDialog] 홈에서 뒤로 가기 → 앱 종료 확인 */
    private fun confirmExit() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.exit_title)
            .setMessage(R.string.exit_message)
            .setPositiveButton(R.string.exit_ok) { _, _ -> finish() }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    /** 탈주 패널티 중이면 남은 시간을 알려 주고 true */
    private fun blockedByPenalty(): Boolean {
        val left = (AccountStore.banLeftMillis(this) + 999) / 1000
        if (left <= 0) return false
        toast(getString(R.string.toast_penalty, (left / 60).toInt(), (left % 60).toInt()))
        return true
    }

    override fun onResume() {
        super.onResume()
        refreshProfile()   // 대기실·게임에서 돌아왔을 때 최신 정보로 다시 그림
        watchRooms()       // 화면이 보이는 동안만 방 목록을 실시간으로 받는다
    }

    override fun onPause() {
        roomsWatch?.stop()
        roomsWatch = null
        super.onPause()
    }

    private fun watchRooms() {
        roomsWatch?.stop()
        roomsWatch = RoomRepository.observeRooms(
            onChange = { list ->
                rooms = list
                renderRooms()
            },
            onError = { toast(getString(R.string.toast_server_error)) }
        )
    }

    // ================= 페이지 전환 · 좌우 스와이프 =================

    private fun showPage(p: Int) {
        page = p
        binding.pageHome.root.show(p == 0)
        binding.pageRooms.root.show(p == 1)
        binding.pageGacha.root.show(p == 2)
        // selected 상태 → 탭 글자색·밑줄이 selector 로 바뀐다 [Ch9 selector]
        binding.tabHome.isSelected = p == 0
        binding.tabRooms.isSelected = p == 1
        binding.tabGacha.isSelected = p == 2
    }

    private var downX = 0f
    private var downY = 0f

    /**
     * [Ch8 터치 이벤트 · rawX] 손가락을 누른 위치(ACTION_DOWN)와 뗀 위치(ACTION_UP)의
     * 화면 기준 x 차이로 좌우 스와이프를 알아낸다.
     * 버튼 위에서 밀어도 인식되도록 화면 전체의 터치를 먼저 받는 dispatchTouchEvent 에서 본다.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!anyOverlayOpen()) {
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                }
                MotionEvent.ACTION_UP -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (abs(dx) > dp(120) && abs(dx) > abs(dy) * 1.5f) {
                        if (dx < 0 && page < 2) showPage(page + 1)
                        if (dx > 0 && page > 0) showPage(page - 1)
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun anyOverlayOpen() = settings.isOpen ||
        binding.createSheet.root.isShown || binding.codeSheet.root.isShown ||
        binding.ratesSheet.root.isShown || binding.pullOverlay.root.isShown || binding.wardrobeSheet.root.isShown

    // ================= 03 홈 =================

    private fun setupHome() {
        val h = binding.pageHome
        h.btnWardrobe.setOnClickListener { openWardrobe() }
        h.btnPlay.setOnClickListener { showPage(1) }

        val w = binding.wardrobeSheet
        w.root.setOnClickListener { w.root.show(false) }   // 어두운 바깥을 누르면 닫힘
        w.btnClose.setOnClickListener { w.root.show(false) }
        w.btnGoGacha.setOnClickListener {
            w.root.show(false)
            showPage(2)
        }
    }

    // ----- 옷장 -----
    private fun openWardrobe() {
        renderWardrobe()
        binding.wardrobeSheet.root.show(true)
    }

    /** 장착 칸 4개 + 가진 아이템 목록 (같은 아이템은 한 줄에 개수로) */
    private fun renderWardrobe() {
        val w = binding.wardrobeSheet
        w.slotList.removeAllViews()
        for (slot in WardrobeSlot.values()) {
            val row = ItemWardrobeSlotBinding.inflate(layoutInflater, w.slotList, false)
            row.txtSlot.setText(slotName(slot))
            val item = AppState.equipped[slot]
            row.txtItem.text = item?.name ?: getString(R.string.wardrobe_none)
            row.txtItem.setTextColor(color(item?.grade?.colorRes ?: R.color.dim))
            w.slotList.addView(row.root)
        }

        val groups = AppState.inventory.groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<GachaItem, Int>> { it.key.grade.ordinal }.thenBy { it.key.name })
        w.txtOwnedTitle.text = getString(R.string.wardrobe_owned, AppState.inventory.size)
        w.emptyBox.show(groups.isEmpty())
        w.itemScroll.show(groups.isNotEmpty())   // 비어 있으면 목록 칸을 숨기고 안내만
        w.itemList.removeAllViews()
        for ((item, count) in groups) {
            val row = ItemWardrobeBinding.inflate(layoutInflater, w.itemList, false)
            row.diamond.backgroundTintList = ColorStateList.valueOf(color(item.grade.colorRes))
            row.txtName.text = if (count > 1) getString(R.string.wardrobe_count, item.name, count) else item.name
            row.txtType.text = getString(R.string.wardrobe_type, item.type, getString(slotName(item.slot)))
            val on = AppState.equipped[item.slot] == item
            row.btnEquip.isSelected = on
            row.btnEquip.setText(if (on) R.string.wardrobe_unequip else R.string.wardrobe_equip)
            row.btnEquip.setOnClickListener {
                AppState.toggleEquip(item)
                AccountStore.saveState(this)
                renderWardrobe()
                refreshProfile()
            }
            w.itemList.addView(row.root)
        }
    }

    private fun slotName(slot: WardrobeSlot) = when (slot) {
        WardrobeSlot.TITLE -> R.string.slot_title
        WardrobeSlot.OUTFIT -> R.string.slot_outfit
        WardrobeSlot.MOTION -> R.string.slot_motion
        WardrobeSlot.ID_CARD -> R.string.slot_id_card
    }

    /** 상단 바와 홈 화면의 내 정보 갱신 */
    private fun refreshProfile() {
        val male = AppState.gender == Gender.MALE
        binding.txtNick.text = AppState.shownNick
        binding.txtCoins.text = "%,d".format(AppState.coins)
        binding.txtChips.text = AppState.chips.toString()

        // 레벨 · 경험치 (LevelRules)
        val pr = AppState.progress
        val need = LevelRules.expToNext(pr.level)
        val maxed = pr.level >= LevelRules.MAX_LEVEL
        binding.txtLevel.text = getString(R.string.level, pr.level)
        binding.progressExp.max = need
        binding.progressExp.progress = if (maxed) need else pr.exp
        binding.imgAvatar.setImageResource(sdImage(AppState.gender))
        binding.imgAvatar.setBackgroundResource(if (male) R.drawable.bg_avatar_male else R.drawable.bg_avatar_female)

        val h = binding.pageHome
        h.txtNick.text = AppState.shownNick
        h.imgCharacter.setImageResource(fullImage(AppState.gender))
        h.glow.setBackgroundResource(if (male) R.drawable.glow_mag else R.drawable.glow_cyan)
        h.txtExp.text = if (maxed) getString(R.string.exp_max) else getString(R.string.home_exp_value, pr.exp, need)

        // 전적: 승 · 패 · 승률 · 진영별 승
        val games = pr.wins + pr.losses
        h.txtStatWins.text = pr.wins.toString()
        h.txtStatLosses.text = pr.losses.toString()
        h.txtStatRate.text = getString(R.string.stat_rate_value, if (games == 0) 0 else pr.wins * 100 / games)
        h.txtStatTeam.text = getString(R.string.stat_team_value, pr.citizenWins, pr.mafiaWins)

        // 옷장에서 장착한 칭호 · 의상
        val title = AppState.equipped[WardrobeSlot.TITLE]
        h.txtTitleBadge.show(title != null)
        h.txtTitleBadge.text = title?.name
        h.txtOutfit.text = AppState.equipped[WardrobeSlot.OUTFIT]?.name ?: getString(R.string.wardrobe_default_outfit)

        refreshPity()
    }

    // ================= 04 게임방 =================

    private fun setupRooms() {
        val r = binding.pageRooms
        r.btnQuick.setOnClickListener { if (!blockedByPenalty()) requestJoin { done -> AppState.quickJoin(rooms, done) } }
        r.btnCreate.setOnClickListener { if (!blockedByPenalty()) openCreateSheet() }
        r.btnCode.setOnClickListener { if (!blockedByPenalty()) openCodeSheet() }
        r.chipAll.setOnClickListener { setFilter(0) }
        r.chipWaiting.setOnClickListener { setFilter(1) }
        r.chipPublic.setOnClickListener { setFilter(2) }
        renderRooms()
    }

    private fun setFilter(f: Int) {
        roomFilter = f
        renderRooms()
    }

    /** 방 목록 다시 그리기: item_room.xml 을 방 개수만큼 inflate 해서 roomList 에 추가 */
    private fun renderRooms() {
        val r = binding.pageRooms
        r.chipAll.isSelected = roomFilter == 0
        r.chipWaiting.isSelected = roomFilter == 1
        r.chipPublic.isSelected = roomFilter == 2

        val shown = rooms.filter {
            roomFilter == 0 || (roomFilter == 1 && !it.playing) || (roomFilter == 2 && !it.locked)
        }
        r.txtRoomCount.text = getString(R.string.rooms_count, shown.size)

        r.roomList.removeAllViews()
        for (room in shown) {
            // [Ch6 뷰 바인딩 이름 규칙] item_room.xml → ItemRoomBinding
            val item = ItemRoomBinding.inflate(layoutInflater, r.roomList, false)
            bindRoom(item, room)
            item.root.setOnClickListener {
                when {
                    blockedByPenalty() -> {}
                    room.locked -> {             // 비밀방은 목록에서 바로 못 들어가고 코드로만
                        toast(getString(R.string.toast_room_locked))
                        openCodeSheet()
                    }
                    else -> requestJoin { done -> AppState.joinRoom(room, done) }
                }
            }
            r.roomList.addView(item.root)
        }
    }

    private fun bindRoom(item: ItemRoomBinding, room: RoomInfo) {
        item.txtCode.text = getString(R.string.room_code_tag, room.code)
        item.txtCode.show(!room.locked)          // 비밀방 코드는 목록에 보이지 않는다
        item.txtLocked.show(room.locked)
        item.txtName.text = room.name
        item.txtPeople.text = getString(R.string.room_people, room.count, room.capacity)
        item.root.alpha = if (room.playing) 0.6f else 1f

        val (status, statusColor) = when {
            room.playing -> R.string.room_playing to R.color.mag
            room.count >= room.capacity -> R.string.room_full to R.color.muted
            else -> R.string.room_waiting to R.color.green
        }
        item.txtStatus.setText(status)
        item.txtStatus.setTextColor(color(statusColor))

        // 정원 막대: 한 칸 = 12dp × 4dp, 찬 자리는 색칠
        val filled = color(if (room.playing) R.color.mag else R.color.cyan)
        repeat(room.capacity) { i ->
            val bar = View(this)
            bar.setBackgroundResource(R.drawable.bg_tag)
            bar.backgroundTintList = ColorStateList.valueOf(if (i < room.count) filled else color(R.color.line))
            val lp = LinearLayout.LayoutParams(dp(12), LinearLayout.LayoutParams.MATCH_PARENT)
            lp.marginEnd = dp(3)
            item.seatBar.addView(bar, lp)
        }
    }

    /** 서버에 입장 · 방 만들기를 요청한다. 응답이 올 때까지 다른 요청은 무시해서 두 번 눌러도 한 번만 처리된다 */
    private fun requestJoin(request: ((AppState.JoinResult) -> Unit) -> Unit) {
        if (joining) return
        joining = true
        request { result ->
            joining = false
            if (!isFinishing && !isDestroyed) handleJoin(result)
        }
    }

    private fun handleJoin(result: AppState.JoinResult) {
        when (result) {
            AppState.JoinResult.OK -> openWaitingRoom()
            AppState.JoinResult.PLAYING -> toast(getString(R.string.toast_room_playing))
            AppState.JoinResult.FULL -> toast(getString(R.string.toast_room_full))
            AppState.JoinResult.NOT_FOUND -> toast(getString(R.string.toast_no_room))
            AppState.JoinResult.ERROR -> toast(getString(R.string.toast_server_error))
        }
    }

    private fun openWaitingRoom() {
        binding.createSheet.root.show(false)
        binding.codeSheet.root.show(false)
        startActivity(Intent(this, WaitingRoomActivity::class.java))
    }

    // ----- 방 만들기 시트 -----
    private fun setupCreateSheet() {
        val s = binding.createSheet
        s.root.setOnClickListener { s.root.show(false) }   // 어두운 바깥을 누르면 닫힘
        s.btnClose.setOnClickListener { s.root.show(false) }
        s.btnMinus.setOnClickListener {
            capacity = (capacity - 1).coerceAtLeast(Rules.MIN_PLAYERS)
            s.txtCapacity.text = capacity.toString()
        }
        s.btnPlus.setOnClickListener {
            capacity = (capacity + 1).coerceAtMost(10)
            s.txtCapacity.text = capacity.toString()
        }
        s.btnCreate.setOnClickListener {
            val name = s.editName.text.toString()
            val locked = s.groupPrivacy.checkedRadioButtonId == R.id.radioPrivate
            requestJoin { done -> AppState.createRoom(name, capacity, locked, done) }
        }
    }

    private fun openCreateSheet() {
        binding.createSheet.txtCapacity.text = capacity.toString()
        binding.createSheet.root.show(true)
    }

    // ----- 코드 입장 시트 -----
    private fun setupCodeSheet() {
        val s = binding.codeSheet
        s.root.setOnClickListener { s.root.show(false) }
        s.btnClose.setOnClickListener { s.root.show(false) }
        s.editCode.doAfterTextChanged {
            s.txtError.text = ""
            val ok = Rules.codeRegex.matches(it.toString().uppercase())
            s.btnEnter.isEnabled = ok
            s.editCode.setBackgroundResource(if (ok) R.drawable.bg_input_ok else R.drawable.bg_input)
        }
        s.btnEnter.setOnClickListener {
            if (joining) return@setOnClickListener
            joining = true
            val code = s.editCode.text.toString().uppercase()
            AppState.joinByCode(code) { result ->
                joining = false
                if (isFinishing || isDestroyed) return@joinByCode
                if (result == AppState.JoinResult.NOT_FOUND) {
                    s.txtError.setText(R.string.code_error_not_found)
                    s.editCode.setBackgroundResource(R.drawable.bg_input_error)
                } else {
                    handleJoin(result)
                }
            }
        }
    }

    private fun openCodeSheet() {
        val s = binding.codeSheet
        s.editCode.setText("")
        s.txtError.text = ""
        s.root.show(true)
    }

    // ================= 05 뽑기 =================

    private fun setupGacha() {
        val g = binding.pageGacha
        g.btnRates.setOnClickListener { binding.ratesSheet.root.show(true) }
        g.btnPullOne.setOnClickListener { doPull(false) }
        g.btnPullTen.setOnClickListener { doPull(true) }

        binding.ratesSheet.root.setOnClickListener { binding.ratesSheet.root.show(false) }
        binding.ratesSheet.btnClose.setOnClickListener { binding.ratesSheet.root.show(false) }

        val p = binding.pullOverlay
        p.btnSkip.setOnClickListener { revealPull() }
        p.btnOk.setOnClickListener { closePull() }
        p.btnAgain.setOnClickListener { doPull(lastPullTen) }
    }

    private fun refreshPity() {
        binding.pageGacha.txtPity.text = getString(R.string.gacha_pity, AppState.pity)
        binding.pageGacha.progressPity.progress = 80 - AppState.pity
        // 칩이 있으면 칩으로 뽑는다고 표시
        binding.pageGacha.txtPullOneCost.setText(if (AppState.pullsWithChips(false)) R.string.gacha_pull_one_chip else R.string.gacha_pull_one_cost)
        binding.pageGacha.txtPullTenCost.setText(if (AppState.pullsWithChips(true)) R.string.gacha_pull_ten_chip else R.string.gacha_pull_ten_cost)
    }

    private fun doPull(ten: Boolean) {
        val items = AppState.pull(ten)
        if (items == null) {
            toast(getString(R.string.toast_no_coins))
            return
        }
        lastPullTen = ten
        AccountStore.saveState(this)
        refreshProfile()

        val p = binding.pullOverlay
        p.root.show(true)
        p.stepDecoding.show(true)
        p.stepResult.show(false)
        p.scanLine.startAnimation(AnimationUtils.loadAnimation(this, R.anim.scan))
        p.btnAgain.setText(if (ten) R.string.gacha_again_ten else R.string.gacha_again_one)
        renderPullResult(items, ten)

        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ revealPull() }, 1500)   // 1.5초 연출 후 결과 공개
    }

    private fun revealPull() {
        handler.removeCallbacksAndMessages(null)
        val p = binding.pullOverlay
        p.scanLine.clearAnimation()
        p.stepDecoding.show(false)
        p.stepResult.show(true)
    }

    private fun closePull() {
        handler.removeCallbacksAndMessages(null)
        binding.pullOverlay.scanLine.clearAnimation()
        binding.pullOverlay.root.show(false)
    }

    /** 결과 카드: 10회는 5장씩 2줄, 1회는 큰 카드 1장 */
    private fun renderPullResult(items: List<GachaItem>, ten: Boolean) {
        val list = binding.pullOverlay.resultList
        list.removeAllViews()
        for (rowItems in items.chunked(5)) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            for ((i, item) in rowItems.withIndex()) {
                val card = ItemGachaCardBinding.inflate(layoutInflater, row, false)
                bindGachaCard(card, item, big = !ten)
                val lp = card.root.layoutParams as LinearLayout.LayoutParams
                if (!ten) {
                    lp.width = dp(200)
                    lp.height = dp(300)
                    lp.weight = 0f
                }
                if (i > 0) lp.marginStart = dp(8)
                row.addView(card.root, lp)
            }
            val rowLp = LinearLayout.LayoutParams(
                if (ten) LinearLayout.LayoutParams.MATCH_PARENT else LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            rowLp.bottomMargin = dp(8)
            list.addView(row, rowLp)
        }
    }

    private fun bindGachaCard(card: ItemGachaCardBinding, item: GachaItem, big: Boolean) {
        val gradeColor = color(item.grade.colorRes)
        // 등급마다 테두리 색이 다른 배경 drawable
        card.root.setBackgroundResource(
            when (item.grade) {
                Grade.COMMON -> R.drawable.bg_item_common
                Grade.RARE -> R.drawable.bg_item_rare
                Grade.SPECIAL -> R.drawable.bg_item_special
            }
        )
        card.txtGrade.text = item.grade.label
        card.txtGrade.setTextColor(gradeColor)
        card.diamond.backgroundTintList = ColorStateList.valueOf(gradeColor)
        card.txtName.text = item.name
        card.txtType.text = item.type
        if (big) {
            card.diamond.layoutParams.width = dp(42)
            card.diamond.layoutParams.height = dp(42)
            card.txtName.textSize = 20f
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
