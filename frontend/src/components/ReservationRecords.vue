<template>
<section id="records" hidden>
      <div class="page-intro"><div><p class="eyebrow">YOUR RESERVATIONS</p><h1 id="records-title">我的预约</h1><p class="page-description">管理预约、查看签到时间，安排好每一次到馆。</p></div></div>
      <form class="list-filters" id="record-filters"><label class="search-field"><span class="visually-hidden">搜索预约</span><input id="record-search" type="search" placeholder="搜索位置、楼层或预约人"></label><label><span class="visually-hidden">预约状态</span><select id="record-status"><option value="">全部状态</option><option value="booked">已预约</option><option value="checked_in">已签到</option><option value="completed">已结束</option><option value="cancelled">已取消</option><option value="missed">未签到</option></select></label><label><span class="visually-hidden">排序</span><select id="record-sort"><option value="desc">时间从新到旧</option><option value="asc">时间从旧到新</option></select></label></form><div class="map-card records-card" id="record-list"></div>
    </section>
</template>
