@Entry
@Component
struct LedgerCard {
  @LocalStorageProp('wide') wide: boolean = false;

  @Builder
  tile(action: string, label: Resource, icon: Resource) {
    Flex({
      direction: this.wide ? FlexDirection.Row : FlexDirection.Column,
      alignItems: ItemAlign.Center,
      justifyContent: FlexAlign.Center
    }) {
      Image(icon)
        .width(this.wide ? 24 : 21)
        .height(this.wide ? 24 : 21)
        .fillColor(action === 'write' ? $r('app.color.on_brand') : $r('app.color.brand'))
        .margin({ right: this.wide ? 9 : 0, bottom: this.wide ? 0 : 4 })
      Text(label)
        .maxLines(1)
        .minFontSize(10)
        .maxFontSize(this.wide ? 16 : 13)
        .fontWeight(FontWeight.Medium)
        .fontColor(action === 'write' ? $r('app.color.on_brand') : $r('app.color.ink'))
    }
    .layoutWeight(1)
    .height('100%')
    .padding(3)
    .borderRadius(this.wide ? 18 : 15)
    .backgroundColor(action === 'write' ? $r('app.color.brand') :
      (action === 'album' ? $r('app.color.brand_soft') : $r('app.color.surface')))
    .accessibilityGroup(true)
    .accessibilityText(label)
    .onClick(() => {
      postCardAction(this, {
        action: 'router',
        abilityName: 'EntryAbility',
        params: { gzAction: action }
      });
    })
  }

  build() {
    Column({ space: 6 }) {
      Row({ space: 6 }) {
        this.tile('write', $r('app.string.desk_write'), $r('app.media.desk_write'))
        this.tile('album', $r('app.string.desk_album'), $r('app.media.desk_album'))
      }.width('100%').layoutWeight(1)
      Row({ space: 6 }) {
        this.tile('review', $r('app.string.desk_review'), $r('app.media.desk_review'))
        this.tile('budget', $r('app.string.desk_budget'), $r('app.media.desk_budget'))
      }.width('100%').layoutWeight(1)
    }
    .width('100%')
    .height('100%')
    .padding(this.wide ? 12 : 9)
    .backgroundColor($r('app.color.paper'))
  }
}
