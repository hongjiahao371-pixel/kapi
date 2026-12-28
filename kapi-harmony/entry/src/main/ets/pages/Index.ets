import { matchesReminder } from '../core/Operations';
import { calendarManager } from '@kit.CalendarKit';
import { reminderPlan } from '../core/ReminderPlan';
import { PrivacyLock, privacyDelay, PRIVACY_DELAYS } from '../core/PrivacyLock';
import { DevicePrivacy } from '../platform/DevicePrivacy';
import { nextEntry } from '../core/ContinueEntry';
import { shortcutRoute, shortcutIssue, canShowQuickEntry } from '../core/ShortcutSession';
import {recycled,similarKey,similarToDeleted,restoreChecked} from '../core/Recycle';
import { RulePreview,previewRule,changeRule,billDay } from '../core/ReviewTools';
import { BookOverview, DailyRows, bookOverview, shiftOverviewMonth } from '../core/LedgerOverview';
import { billReview, ReviewResult, REVIEW_MODES, refundable, refundCandidates, linkRefund, newRefund } from '../core/BillReview';
import { importLiveProgress } from '../platform/ImportLiveProgress';
import { ExchangeEntry, ExchangeCatalog, codeMarket, localExchangeChoices } from '../core/ExchangeInstrument';
import { ExchangeClient } from '../platform/ExchangeClient';
import { HoldingSource, HoldingGroup, HoldingBatchItem, holdingGroups, resolveHoldingGroups, costNeedsReview, resolveCost, investmentSection, reviewedHoldingSelectionReady, impliedCost, changeHoldingQuantity, costPreview } from '../core/HoldingBatch';
import { InvestmentDividend, dividends, dividendSymbol, dividendStatus, saveDividend, removeDividend, estimateDividendQuantity } from '../core/Dividends';
import { DividendMatch, matchAnnouncement } from '../core/DividendAnnouncements';
import { DividendClient } from '../platform/DividendClient';
import { ReverseRepo, RepoCandidate, repos, repoName, repoStatus, repoSummary, parseRepos, resolveRepoDates, saveRepos, repoID } from '../core/ReverseRepo';
import { chinaDay } from '../core/InvestmentDates';
import { OCRLine } from '../core/OCRLayout';
import { ImportBatch, importHistory, previewImportUndo, undoImport, commitImportWithHistory, importSkipText, undoDetails, batchAddedText } from '../core/ImportHistory';
import { IMPORT_VIEWS, importInView, importPickable, selectImportRows, importCounts, importTotals, importReviewMessage, originalCategoryText } from '../core/ImportReview';
import { bulkCategoryIDs, bulkOrganize } from '../core/BulkOperations';
import { MonthlyInsight, MerchantTotal, monthlyInsight, annualTotals, annualCSV, changePercentage } from '../core/Analytics';
import { KeyboardAvoidMode, curves, promptAction } from '@kit.ArkUI';
import { categoryImage } from './CategoryArt';
import { browseCategories, frequentCategories, createCategory } from '../core/CategoryBrowser';
import { common, bundleManager } from '@kit.AbilityKit';
import { util } from '@kit.ArkTS';
import { LedgerStore } from '../platform/LedgerStore';
import { ScreenshotOCR, ReceiptReadFailure, screenshotFingerprint } from '../platform/ScreenshotOCR';
import { FamilyBooks } from '../platform/FamilyBooks';
import { ReminderScheduler } from '../platform/ReminderScheduler';
import { BudgetBoard, BudgetLine, budgetBoard, newBudgetID, applyBudget, orderedReminders, applyReminder } from '../core/BudgetPlanner';
import { FamilyProfile, FamilySpace, familyEditable, familyAuthor } from '../core/Family';
import { Receipt, parseDate, attachScreenshotIdentity, parseReceipt } from '../core/Receipt';
import {preferences} from '@kit.ArkData';
import {ACCOUNT_KINDS, AccountKind, Trade, Quote, Position, AccountValue, Budget, trades, quotes, positions, accountValue, saveTrade, removeTrade, transfer, budgets, saveQuotes, safe, signedMoney} from '../core/Finance';
import {saveAccount,saveBook,archiveBook,deleteMonth,exportCSV,backup,restoreBackup,AccountDraft,Recurring,advanceRecurring,removeRecurring,saveReviewedBill,editCategory,archiveCategory} from '../core/Operations';
import { picker } from '@kit.CoreFileKit';
import { CloudConfig, emptyCloudConfig } from '../core/CloudVision';
import { CloudClient } from '../platform/CloudClient';
import { AppSettings } from '../platform/AppSettings';
import { diagnostics, exportText, saveDiagnostic } from '../platform/Diagnostics';
import { freshQuote } from '../core/PublicQuoteParser';
import { PublicQuoteClient } from '../platform/PublicQuotes';
import { HoldingCandidate, FundCatalog, FundMatch, FundEntry, parseHoldings, matchFund, saveOpening } from '../core/Holdings';
import { Decision, Candidate, Rule, Condition, Control, merchantKey, resolve, rules, encodeConditions, conditions, editRule, MerchantHistory, learningRows, toggleMerchantLearning, resetLearning, readLearningControls } from '../core/CategoryIntelligence';
import { ImportTable, ImportParsed, ImportPreviewRow, IMPORT_FIELDS, IMPORT_FIELD_LABELS, previewImport, repairImport, commitImport, parseImport, applyImportAI, categoryMappingKey, importFieldPrompt, importAccountCandidates, inspectImport, sourceCategory } from '../core/SmartImport';
import { ImportSuggestion, planImportSuggestions, parseImportSuggestions, suggestionCurrent, suggestionEligible } from '../core/ImportSuggestion';
import { ImportMemoryEntry, readImportMemory, restoreImportMemory, learnedImportCategories, learnCommittedImport } from '../core/ImportLearning';
import { BillFiles, readBillBytes, decodeBillText } from '../platform/BillFiles';
import { ballOptions, ballDurationText } from '../core/CaptureTap';
import { quickCapture } from '../platform/QuickCapture';
import { receiptLiveView } from '../platform/ReceiptLiveView';
import { CaptureAccess, captureAvailability, ballAvailability, captureBanner } from '../core/QuickCapture';
import { liveReportText } from '../core/LiveViewReport';
import { capturePlan, saveCapturePlan } from '../core/CaptureBatch';
import { CaptureItem, captureAlreadySaved, pendingForReview, savedCaptureRows, pendingMatch, canClearPosted, exactSavedCapture } from '../core/CaptureInbox';
import { RepeatSelection, ReviewedBill, prepareRepeat, saveConfirmedRepeat } from '../core/Operations';
import {verifyPro} from '../platform/ProLicense';
import {ProEntitlements} from '../platform/ProEntitlements';
import {PRICING_SUMMARY, PRO_FEATURES, PLATFORM_PREMIUM} from '../core/ProPolicy';
import { SavingsGoal, changeSavings, savingsStatus, ExpensePlan, PlanPeriod, Repayment, PlanStatus, trackerScope, parseTracking, trackerCandidates, planStatus, expensePlan, changePlan, installments, incomeRoom } from '../core/PlanTracker';
import { voucherKey } from '../core/PrivateVoucher';
import { storeVoucher, voucherNames, unlinkVoucher, voucherURI, exportVoucher } from '../platform/VoucherStore';
import { readPlans, writePlans, readSavings, writeSavings } from '../platform/PlanStore';
import { PlannerDay, PlannerMonth, plannerMonth, defaultPlannerDay, previewReminder } from '../core/MonthlyPlanner';
import { PeriodStatistics, CategoryAmount, periodStatistics, movePeriod } from '../core/PeriodStatistics';
import { chartColor, chartShare, RingBreakdown, ringBreakdown, SignedBar, signedBars } from '../core/StatisticsChart';
import { summarizePositions, InvestmentSummary, averageHoldingCost, saveManualQuote, useOpeningPrice } from '../core/Finance';
import { Draft, LedgerRecord, Totals, str, num, moneyText, parseMoney, accountAvailable, Ledger } from '../core/Ledger';
import { FX_CODES, FX_NAMES, CurrencyConversion, receiptCurrency, calculateAmount, convertAmount, parseConversion, conversionLabel } from '../core/AmountTools';
import { referenceRate } from '../platform/ReferenceRate';
import { exportTransfer } from '../core/LedgerTransfer';
import { importHash } from '../core/ImportHash';
import { NASClient, SyncCounts } from '../platform/NASClient';
import { openPanel, PanelSession } from '../core/NASPanel';
import { canInviteFromPanel, invitePanelURL, ownFamilyFile } from '../core/FamilyExport';
import { FamilyTarget, SnapshotInfo, checkTarget, familyTargets, runFamilyTargets } from '../core/FamilyMaintenance';


const uiIcons:Record<string,string>={
  "arrow": "M4 12h16m-7-7 7 7-7 7",
  "back": "m15 6-6 6 6 6",
  "bank": "M2 9l10-6 10 6H2Zm3 3v6m5-6v6m4-6v6m5-6v6M3 21h18",
  "book": "M7 3h11a2 2 0 0 1 2 2v16H6a3 3 0 0 1-3-3V6a3 3 0 0 1 3-3h1M3 18a3 3 0 0 1 3-3h14M8 7h7M8 11h4M16 15v6",
  "budget": "M21 12a9 9 0 1 1-9-9m5 9a5 5 0 1 1-5-5m0 5 9-9m-4 1v3h3",
  "calendar": "M6 5h12q3 0 3 3v10q0 3-3 3H6q-3 0-3-3V8q0-3 3-3ZM3 10h18M8 3v4m8-4v4M8 15h.5m4 0h.5",
  "card": "M5 5h14a3 3 0 0 1 3 3v8a3 3 0 0 1-3 3H5a3 3 0 0 1-3-3V8a3 3 0 0 1 3-3Zm-2 5h18M6 15h4",
  "category": "M4 4h6v6H4ZM14 4h6v6h-6ZM4 14h6v6H4ZM14 14h6v6h-6Z",
  "chart": "M10 3a9 9 0 1 0 11 11H10ZM14 2v8h8a9 9 0 0 0-8-8ZM10 14v7",
  "check": "m4 12 5 5L20 6",
  "chevron": "m9 6 6 6-6 6",
  "clock": "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0ZM12 7v6l4 2",
  "close": "M6 6l12 12M18 6 6 18",
  "coins": "M3 6c0-4 12-4 12 0s-12 4-12 0v11c0 2 3 3 6 3M3 11c0 2 3 3 6 3m6-8v3M22 16a5.5 5.5 0 1 1-11 0 5.5 5.5 0 1 1 11 0Z",
  "down": "m6 9 6 6 6-6",
  "edit": "M4 16 16 4q2-2 4 0t0 4L8 20l-5 1Zm10-10 4 4",
  "filter": "M3 5h5m4 0h9M3 12h11m4 0h3M3 19h4m4 0h10M9 2v6m7 1v6m-7 1v6",
  "growth": "M3 17l6-7 4 4 8-9m-6 0h6v6M3 21h18",
  "help": "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0ZM9 9a3 3 0 1 1 5 2c-1 1-2 1-2 3m0 3h.1",
  "import": "M12 3v12m-5-5 5 5 5-5M4 15v4q0 2 2 2h12q2 0 2-2v-4",
  "list": "M4 6h.5M9 6h11M4 12h.5M9 12h11M4 18h.5M9 18h11",
  "lock": "M6 10h12a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2ZM8 9V7a4 4 0 0 1 8 0v2m-4 6v2",
  "panel": "M4 4h16v6H4ZM4 14h16v6H4Z",
  "people": "M14 8a4 4 0 1 1-8 0 4 4 0 1 1 8 0ZM2 21c0-8 15-8 15 0m0-16q5 2 0 7m1 4q4 1 4 5",
  "plus": "M5 12h14M12 5v14",
  "pro": "M2 7l5 4 5-7 5 7 5-4-3 10H5ZM6 21h12",
  "receipt": "M5 3h14v18l-3-2-4 2-4-2-3 2ZM9 8h6m-6 4h4",
  "scan": "M3 8V5q0-2 2-2h3M16 3h3q2 0 2 2v3M21 16v3q0 2-2 2h-3M8 21H5q-2 0-2-2v-3M5 12h14M8 8h6M8 16h5",
  "search": "M17 10a7 7 0 1 1-14 0 7 7 0 1 1 14 0Zm-2 5 6 6",
  "settings": "M9.5 3.5 10 2h4l.5 1.5 2.2 1.3 1.8-.3 2 3.5-1 1.4v2.9l1.5 1.8-2.2 4-2-.3-2.2 1.3L14 22h-4l-.7-2.2-2.5-1.4-1.8.5-2.2-4 1.4-1.7v-3L3 8l2.3-3.7 2.1.4Zm6 8.5a3.5 3.5 0 1 0-7 0 3.5 3.5 0 1 0 7 0Z",
  "spark": "M10 4q1 9 9 9-8 0-9 9-1-9-8-9 7 0 8-9ZM18 2v6m-3-3h6",
  "swap": "M4 8h16l-5-5M20 16H4l5 5",
  "sync": "M3 10a9 9 0 0 1 15-5l2.5 2.5m0-5v5h-5M21 14a9 9 0 0 1-15 5l-2.5-2.5m0 5v-5h5",
  "trash": "M4 6h16M9 6V3h6v3m3 0-1 15H7L6 6m4 5v5m4-5v5",
  "up": "m6 15 6-6 6 6",
  "wallet": "M20 10V8a2 2 0 0 0-2-2H5a2 2 0 0 1 0-4h12M3 4v14a2 2 0 0 0 2 2h13a2 2 0 0 0 2-2v-2M21 10h-5a3 3 0 1 0 0 6h5Zm-5 3h.2"
};

@Styles function glassPanel() {
  .backgroundColor($r('app.color.surface'))
  .borderRadius(20)
  .padding(18)
  .width('100%')
}
@Extend(Select) function optionField() {
  .height(48).borderRadius(14).backgroundColor($r('app.color.field')).fontColor($r('app.color.ink'))
}
@Extend(Button) function actionButton() {
  .height(50).borderRadius(25).fontSize(16).fontWeight(FontWeight.Medium).stateEffect(true)
  .backgroundColor($r('app.color.brand')).fontColor($r('app.color.on_brand'))
}
@Extend(Button) function quietButton() {
  .height(48).borderRadius(24).fontSize(15).stateEffect(true).backgroundColor($r('app.color.brand_soft')).fontColor($r('app.color.brand'))
}
// Bind the selected style at the call site. A primitive @Builder argument keeps its initial value.
@Extend(Button) function ballChoiceStyle(selected:boolean) {
  .fontSize(14).fontWeight(selected?FontWeight.Medium:FontWeight.Regular)
  .backgroundColor(selected?$r('app.color.brand'):$r('app.color.surface'))
  .fontColor(selected?$r('app.color.on_brand'):$r('app.color.ink')).height(42).borderRadius(16)
  .border({width:selected?0:1,color:$r('app.color.divider')}).layoutWeight(1)
}
function dateText(time: number): string {
  const d = new Date(time);
  return d.getFullYear()+'-'+String(d.getMonth()+1).padStart(2,'0')+'-'+String(d.getDate()).padStart(2,'0')+' '+String(d.getHours()).padStart(2,'0')+':'+String(d.getMinutes()).padStart(2,'0')+':'+String(d.getSeconds()).padStart(2,'0');
}

interface FieldBinding {label:string;value:string;change:(v:string)=>void;controlID?:string;}
interface RuleConditionView {conditions:Condition[];}

@Entry
@Component
struct Index {
  @State privacyBlocked:boolean=true;
  @State privacyEnabled:boolean=false;
  private guard:PrivacyLock=new PrivacyLock();
  private devicePrivacy:DevicePrivacy=new DevicePrivacy();
  @State privacySeconds:number=0;
  @State privacyBusy:boolean=false;
  @State privacyHint:string='';
  @State blindWriting:boolean=false;
  @State blindPending:boolean=false;
  @State blindAmount:string='';
  @State blindNote:string='';
  @State blindIncome:boolean=false;
  @State privateConfirmShown:boolean=false;
  private privateOptions?:promptAction.ShowDialogOptions;
  private privateReply?:(response:promptAction.ShowDialogSuccessResponse)=>void;

  @StorageLink('captureAppForeground') @Watch('foregroundChanged') captureAppForeground:boolean=false;
  @State captureAutoReview:boolean=true;
  @StorageLink('captureQueueRevision') @Watch('incomingChanged') captureQueueRevision:number=0;
  @State pendingScreens:CaptureItem[]=[];
  @State capturePendingCount:number=0;
  private captureReady:boolean=false;
  private captureOpening:boolean=false;
  @State captureReviewID:string='';
  private captureSnapshot:CaptureItem|undefined;
  private captureReviewBook:string='';
  private captureReviewSpace:string='';
  @State postedUncertain:boolean=false;
  @State postedMatches:LedgerRecord[]=[];
  @State repeatSelection:RepeatSelection|undefined=undefined;
  private postedOrigin:string='账本';
  private postedEditVersion:string='';
  private reviewedKey():string{return 'reviewed-captures-'+this.store.storageNamespace;}
  private seenCaptures():string[]{
    try{
      const ids=JSON.parse(this.uiPrefs?.getSync(this.reviewedKey(),'[]') as string) as string[];
      if(Array.isArray(ids)&&ids.length<=5)return ids;
    }catch{}
    return [];
  }
  private notePresented(id:string):void{
    const seen=this.seenCaptures();
    const ids=quickCapture.pendingItems(this.store.storageNamespace).filter((item:CaptureItem)=>item.id===id||seen.includes(item.id)).map((item:CaptureItem)=>item.id);
    try{this.uiPrefs?.putSync(this.reviewedKey(),JSON.stringify(ids));this.uiPrefs?.flush().catch(()=>{});}catch{}
  }
  @StorageLink('incomingImageURI') @Watch('incomingChanged') incomingImageURI:string='';
  @StorageLink('incomingCapturedReceipt') @Watch('incomingChanged') incomingCapturedReceipt:string='';
  @StorageLink('receiptCardCommand') @Watch('cardCommandChanged') receiptCardCommand:string='';
  @StorageLink('shareIncomingError') shareIncomingError:string='';
  @State captureAccess:CaptureAccess={api:0,captureGranted:false,ballGranted:false,ballSupported:false};
  @StorageLink('captureBallState') captureBallState:string='';
  @StorageLink('captureBallActive') captureBallActive:boolean=false;
  @StorageLink('captureTaskActive') captureTaskActive:boolean=false;
  @StorageLink('captureSessionState') captureSessionState:string='';
  @State captureDelaySeconds:number=5;
  @State ballTrial:boolean=false;
  @State ballMinutes:number=10;
  @State ballSingle:boolean=false;
  @State ballDetails:boolean=false;
  @State liveStatus:string='尚未检查';
  @StorageLink('importProgressReport') importProgressReport:string='';
  @StorageLink('receiptCardState') receiptCardState:string='';
  @State hasIncoming:boolean=false;
  @StorageProp('ledgerStorageName') storageName:string='ledger-v1';
  private uiPrefs?:preferences.Preferences;
  private transitioning:boolean=false;
  private navigationToken:number=0;
  @State reduceMotion:boolean=false;
  @State notice:string='';
  @State editReturn:string='账本';
  private navDirection:number=1;
  private tabChange:boolean=false;
  @State statsPeriod:string='月';
  @State statsDate:string=chinaDay();
  @State statsDirection:string='EXPENSE';
  @State period:string='月';
  @State excludeBudget:boolean=false;
  @State tags:string='';
  @State pendingID:string='';
  @State categoryUserChosen:boolean=false;
  @State editorAutomatic:boolean=false;
  @State accountScopes:string[]=[];
  @State pendingTransferID:string='';
  @State pendingTradeID:string='';
  @State pendingAccountID:string='';
  @State budgetMonth:string=chinaDay().slice(0,7);
  @State budgetEditID:string='';

  @State displayLedger:Ledger=new Ledger('ui',()=>util.generateRandomUUID(true));
  private store: LedgerStore = new LedgerStore();
  private personalStore:LedgerStore=new LedgerStore();
  private familyBooks:FamilyBooks=new FamilyBooks('ledger-v1',new NASClient());
  @State familyProfile:FamilyProfile|undefined=undefined;
  @State activeFamilyID:string='';
  private reminderScheduler:ReminderScheduler=new ReminderScheduler();
  @State backgroundReminders:boolean=false;
  @State reminderStatus:string='';
  @State reminderTestStatus:string='';
  @State calendarStatus:string='';
  private calendarBusy:boolean=false;
  @StorageLink('reminderOpen') @Watch('reminderCommandChanged') reminderOpen:string='';
  @State familyCode:string='';
  @State snapshotItems:SnapshotInfo[]=[];
  @State snapshotsLoaded:boolean=false;
  @State familyInfo:string='个人账本只同步到自己的空间，家庭账本由成员共享。';
  private ocr: ScreenshotOCR = new ScreenshotOCR();
  private nas: NASClient = new NASClient();
  private versionLabel(): string {
    try { return '归账 · 鸿蒙开发版 ' + bundleManager.getBundleInfoForSelfSync(0).versionName; }
    catch { return '归账 · 鸿蒙开发版'; }
  }
  @State loaded: boolean = false;
  @State busy: boolean = false;
  @State error: string = '';
  @State page: string = '账本';
  @State rows: LedgerRecord[] = [];
  @State billLimit:number=100;
  private filterLedger:Ledger|undefined=undefined;
  private filterKey:string='';
  private filterCache:LedgerRecord[]=[];
  @State month: string = dateText(Date.now()).slice(0,7);
  @State search: string = '';
  @State historyFrom:string='';
  @State historyTo:string='';
  @State historyMode:string='全部';
  @State historyLimit:number=50;
  @State showDates:boolean=false;
  @State refundTarget:string='';
  @State refundID:string='';
  @State refundValue:string='';
  @State refundTime:string='';
  @State refundAccount:string='';
  @State originalQuery:string='';
  @State refundLimit:number=30;
  private reviewCache?:ReviewResult;
  private reviewKey:string='';
  private reviewLedger?:Ledger;
  @State statsCategory: string = '';
  @State editID: string = '';
  @State amount: string = '';
  @State amountPanel:string='';
  @State amountExpression:string='';
  private amountReplace:boolean=false;
  @State fxRequired:boolean=false;
  @State fxJson:string='';
  @State fxBase:number=0;
  private fxSuggestion:string='';
  private fxSuggestedAmount:string='';
  @State fxCode:string='';
  @State fxOriginal:string='';
  @State fxRate:string='';
  @State fxDay:string='';
  @State fxSource:string='手动汇率';
  @State fxSettled:boolean=false;
  @State fxActual:string='';
  @State entryDirection: string = 'EXPENSE';
  @State merchant: string = '';
  @State note: string = '';
  @State time: string = '';
  @State accountID: string = '';
  @State categoryID: string = '';
  @State ledgerID: string = 'L1';
  @State externalKey: string = '';
  @State evidenceKey:string='';
  @State creationCandidate:string='';
  @State reviewReason: string = '';
  @State categoryParent: string = '';
  @State newCategory: string = '';
  @State categoryEditID:string='';
  @State categoryEditName:string='';
  @State categoryEditIcon:string='';
  @State newAccount: string = '';
  @State categoryOrigin: string = '记一笔';
  @State nasURL: string = '';
  @State pairCode: string = '';
  @State pairedAddress:string='';
  @State syncInfo: string = 'NAS 为可选项，离线记账不受影响';

  @State accountEditID:string='';
  @State accountEditorOrigin:string='账户管理';
  @State accountSearch:string='';
  @State accountName:string='';
  @State accountKind:string='CASH';
  @State accountCurrency:string='CNY';
  @State accountBalance:string='';
  @State accountAt:string='';
  @State accountIncluded:boolean=true;
  @State accountHidden:boolean=false;
  @State bookName:string='';
  @State bookEditID:string='';
  @State budgetAmount:string='';
  @State budgetCategoryID:string='';
  @State transferID:string='';
  @State transferFrom:string='';
  @State transferTo:string='';
  @State transferAmount:string='';
  @State transferTime:string='';
  @State transferNote:string='';
  @State investmentAccount:string='';
  @State tradeID:string='';
  @State tradeName:string='';
  @State tradeCode:string='';
  @State tradeMarket:string='FUND';
  @State tradeAction:string='BUY';
  @State tradeQuantity:string='';
  @State tradeCash:string='';
  @State tradeFee:string='0';
  @State tradeTime:string='';
  @State recurringID:string='';
  @State recurringTitle:string='';
  @State recurringAmount:string='';
  @State recurringDate:string='';
  @State recurringFrequency:string='MONTHLY';
  @State proCode:string='';
  @State proHolder:string='';
  @State proEnabled:boolean=false;
  private pro:ProEntitlements=new ProEntitlements();

  private cloud:CloudClient=new CloudClient((options:promptAction.ShowDialogOptions)=>this.protectedDialog(options));
  private cloudSettings:AppSettings=new AppSettings();
  private files:BillFiles=new BillFiles();
  private exchangeCatalog:ExchangeEntry[]=[];
  private catalog:FundCatalog={source:'',updatedAt:'',entries:[]};
  private lastImage:string='';
  private imageRevision:number=0;
  private imageDigest:string='';
  private lastHoldingImage:string='';
  @State cloudURL:string='';
  @State cloudModel:string='';
  @State cloudKey:string='';
  @State cloudOnly:boolean=false;
  @State cloudInfo:string='';
  @State categoryCandidates:Candidate[]=[];
  @State learningEnabled:boolean=true;
  @State recycleKind:string='txn';
  @State recycleQuery:string='';
  @State recycleLimit:number=25;
  private ruleScroll:Scroller=new Scroller();
  @State ruleID:string='';
  @State rulePatternKind:string='MERCHANT_EXACT';
  @State rulePrevious:string='';
  @State ruleSpace:string='';
  @State learningQuery:string='';
  @State learningLimit:number=15;
  @State learningRevision:number=0;
  @State ruleMerchant:string='';
  @State ruleExact:boolean=true;
  @State ruleProduct:string='';
  @State ruleAccount:string='';
  @State ruleDirection:string='EXPENSE';
  @State ruleCategoryID:string='';
  @State importParsed:ImportParsed|undefined=undefined;
  @State importItems:ImportPreviewRow[]=[];
  @State importAccount:string='';
  @State importPage:number=0;
  @State importView:string='全部';
  @State preserveImportCategories:boolean=false;
  @State importRevision:number=0;
  @State importSuggestions:ImportSuggestion[]=[];
  @State importScope:string='';
  @State holdingRevision:number=0;
  @State importResult:string='';
  @State importMappings:Record<string,string>={};
  @State importIndex:number=-1;
  @State repairNature:string='';
  @State importRemember:boolean=true;
  @State repairTime:string='';
  @State repairAmount:string='';
  @State repairMerchant:string='';
  @State repairNote:string='';
  @State repairDirection:string='EXPENSE';
  @State repairAccount:string='';
  @State repairToAccount:string='';
  @State repairCategory:string='';
  @State repairCategoryChanged:boolean=false;
  @State mappingSource:string='';
  @State holdingGroupsState:HoldingGroup[]=[];
  @State holdingChoices:Record<string,number>={};
  @State holdingImages:string[]=[];
  @State importProgressEnabled:boolean=false;
  @State holdingTotal:number=0;
  @State holdingDone:number=0;
  @State holdingLocal:boolean=true;
  @State holdingCancelling:boolean=false;
  private holdingSession:number=0;
  @State exchangeChoices:ExchangeEntry[][]=[];
  @State holdingFeeInputs:string[]=[];
  @State holdingCostChoices:string[]=[];
  @State quoteAutomatic:boolean=false;
  @State quoteMessage:string='';
  private quoteRevision:number=0;
  @State manualPrice:string='';
  @State manualSymbol:string='';
  @State manualDate:string='';
  @State investmentSectionName:string='全部';
  @State dividendForm:Record<string,string>={};
  private dividendEditing:InvestmentDividend|undefined;
  @State announcementReviews:DividendMatch[]=[];
  @State dividendInfo:string='';
  @State repoForm:Record<string,string>={};
  private repoEditing:ReverseRepo|undefined;
  private repoImporting:boolean=false;
  private repoCandidateIndex:number=-1;
  @State repoCandidates:RepoCandidate[]=[];
  @State repoScreenshotDate:string='';
  @State repoResolvedDate:string='';
  @State repoInfo:string='';
  @State bulkIDs:string[]=[];
  @State bulkCategoryID:string='';
  @State bulkDestination:string='';
  @State annualMetric:string='净支出';
  @State advancedMonth:string=chinaDay().slice(0,7);
  @State advancedYear:string=chinaDay().slice(0,4);
  private importBatchID:string='';
  @State holdingRows:HoldingCandidate[]=[];
  @State holdingCosts:string[]=[];
  @State holdingSelected:number[]=[];
  @State holdingAt:string='';
  @State openingPriceDate:string='';
  @State holdingError:string='';
  @State holdingMatches:FundMatch[]=[];
  @State diagnosticText:string='';
  @State diagnosticProbe:boolean=false;

  async loadPrivacy():Promise<void>{
    if(!this.uiPrefs)throw new Error('隐私设置读取失败');
    const stored=this.uiPrefs.getSync('privacy-lock-seconds',-1);
    this.privacyEnabled=stored!==-1;
    this.privacySeconds=typeof stored==='number'?privacyDelay(stored):0;
    this.guard.configure(this.privacyEnabled,this.privacySeconds);
    this.privacyBlocked=this.guard.blocked();
    if(this.privacyEnabled){
      try{await this.protectWindow();}catch{this.privacyHint='窗口保护暂不可用，请重试';}
    }
  }
  async protectWindow():Promise<void>{
    await this.devicePrivacy.protect(this.context(),true);
    try{this.devicePrivacy.monitor(()=>this.lockPrivacy());}catch{}
  }
  clearBlindFields():void{
    this.blindWriting=false;this.blindAmount='';this.blindNote='';this.blindIncome=false;
  }
  coverPrivacy():void{
    this.privacyBlocked=this.guard.blocked();
    this.privacyHint='';this.clearBlindFields();this.protectedClock=false;
    // Don't replay a previous launcher action on an unrelated unlock.
    this.shortcutCommand='';
    this.closePrivateDialog(-1);
    this.cloud.cancel();
    this.receiptCardCommand='';
    receiptLiveView.stop().catch(()=>{});
    importLiveProgress.stop().catch(()=>{});
  }
  lockPrivacy():void{
    this.devicePrivacy.cancel();
    if(!this.privacyEnabled){this.guard.hide(-1);return;}
    this.guard.lock();this.coverPrivacy();
    this.imageRevision++;
  }
  privacyLeaving():void{
    this.queuedTab='';
    this.devicePrivacy.cancel();
    if(!this.loaded)return;
    if(this.privacyEnabled&&!this.devicePrivacy.monitored())this.guard.lock();
    this.guard.hide(this.devicePrivacy.uptime());
    if(this.privacyEnabled)this.coverPrivacy();
  }
  privacyReturning():void{
    if(!this.loaded||!this.privacyEnabled)return;
    this.guard.resume(this.devicePrivacy.uptime());
    this.privacyBlocked=this.guard.blocked();
    if(!this.privacyBlocked){this.routeShortcut();this.reminderCommandChanged();}
  }
  // A single preference holds both the setting and the grace period. Never consume
  // a successful result after a screen lock, app switch or newer request.
  async verifyPrivacy(enable:boolean,seconds:number):Promise<void>{
    if(!this.uiPrefs||!this.loaded||!this.captureAppForeground||this.privacyBusy||this.blindWriting)return;
    const unlock=this.privacyBlocked;
    if(unlock&&(!enable||!this.privacyEnabled||seconds!==this.privacySeconds))return;
    const prefs=this.uiPrefs;
    const old=this.privacyEnabled?this.privacySeconds:-1;
    const delay=privacyDelay(seconds);
    const ticket=this.guard.ticket();
    this.privacyBusy=true;this.privacyHint='';
    try{
      if(enable)await this.protectWindow();
      if(!this.guard.current(ticket)||!this.captureAppForeground)return;
      const ok=await this.devicePrivacy.request(unlock?'解锁归账':!enable?'关闭归账隐私锁':this.privacyEnabled?'修改自动锁定时间':'开启归账隐私锁');
      if(!this.guard.current(ticket)||!this.captureAppForeground)return;
      if(!ok){this.privacyHint='验证未通过，可重新验证';return;}
      if(!unlock){
        if(enable&&!this.privacyEnabled){
          await quickCapture.stop();await receiptLiveView.stop();await importLiveProgress.stop();
          this.captureBallActive=false;this.ballDetails=false;
        }
        if(!this.guard.current(ticket)||!this.captureAppForeground)return;
        try{
          prefs.putSync('privacy-lock-seconds',enable?delay:-1);
          await prefs.flush();
          if(!this.guard.current(ticket)||!this.captureAppForeground){
            prefs.putSync('privacy-lock-seconds',old);
            await prefs.flush();
            return;
          }
        }catch{
          prefs.putSync('privacy-lock-seconds',old);
          await prefs.flush();
          this.privacyHint='设置未保存，请重试';return;
        }
        this.privacyEnabled=enable;this.privacySeconds=delay;
      }
      if(!this.guard.authenticated(ticket,enable,delay)||!this.captureAppForeground){
        this.guard.configure(enable,delay);
      }
    }catch{
      this.privacyHint='验证暂不可用，请检查系统锁屏密码和设备安全设置';
      return;
    }finally{
      if(!this.privacyEnabled){
        this.devicePrivacy.stopMonitoring();
        await this.devicePrivacy.protect(this.context(),false).catch(()=>{});
      }
      this.privacyBusy=false;
    }
    // Dispatch only after the verification guard is down. A watch, a foreground
    // event and this completion can all observe the same launcher request.
    this.privacyBlocked=this.guard.blocked();
    if(unlock&&!this.privacyBlocked&&this.captureAppForeground){
      this.routeShortcut();this.reminderCommandChanged();this.incomingChanged();
    }
  }
  stageBlindEntry():void{
    if(!this.privacyBlocked||!this.captureAppForeground||!this.blindWriting||this.privacyBusy)return;
    if(!this.guard.stage(this.blindAmount,this.blindIncome?'INCOME':'EXPENSE',this.blindNote,Date.now())){
      this.privacyHint='请输入有效金额，最多两位小数';return;
    }
    this.clearBlindFields();this.blindPending=true;this.privacyHint='';
  }
  reviewBlindEntry():void{
    if(this.privacyBlocked||!this.captureAppForeground||this.busy||this.transitioning||!this.isTab(this.page))return;
    const draft=this.guard.take();if(!draft)return;
    this.blindPending=false;
    this.begin(undefined,false);
    this.amount=draft.amount;this.note=draft.note;this.entryDirection=draft.direction;
    this.time=dateText(draft.occurredAt);this.accountID='';
    this.reviewReason='锁定时暂存，请核对账本、分类和账户';
    this.navigate('记一笔');
  }
  // Native dialogs can outlive the underlying page. Under the lock, show
  // confirmations inside the protected tree and cancel them on concealment.
  protectedDialog(options:promptAction.ShowDialogOptions):Promise<promptAction.ShowDialogSuccessResponse>{
    if(!this.privacyEnabled)return this.getUIContext().getPromptAction().showDialog(options);
    if(!this.captureAppForeground||this.privacyBlocked||this.privateConfirmShown||this.protectedClock){
      return Promise.resolve<promptAction.ShowDialogSuccessResponse>({index:-1});
    }
    return new Promise<promptAction.ShowDialogSuccessResponse>((resolve)=>{
      this.privateOptions=options;this.privateReply=resolve;this.privateConfirmShown=true;
    });
  }
  closePrivateDialog(index:number):void{
    const reply=this.privateReply;
    this.privateReply=undefined;this.privateOptions=undefined;this.privateConfirmShown=false;
    if(reply)reply({index:this.privacyBlocked||!this.captureAppForeground?-1:index});
  }

  onPageHide():void{this.privacyLeaving();this.imageRevision++;this.cloud.cancel();}
  onPageShow():void{if(this.captureAppForeground)this.privacyReturning();}
  aboutToDisappear():void{this.privacyLeaving();this.devicePrivacy.stopMonitoring();this.holdingSession++;this.imageRevision++;this.revealDock();importLiveProgress.stop().catch(()=>{});quickCapture.stop().catch(()=>{});receiptLiveView.stop().catch(()=>{});}
  aboutToAppear(): void { this.getUIContext().setKeyboardAvoidMode(KeyboardAvoidMode.RESIZE); this.load(); }
  async load(): Promise<void> {
    try { this.store=new LedgerStore(this.storageName);const entitlementIndex=await preferences.getPreferences(this.getUIContext().getHostContext() as common.UIAbilityContext,{name:this.storageName+'_index'});const hadLocalData=!!(await entitlementIndex.get('head','') as string);try{await this.pro.open(this.getUIContext().getHostContext() as common.UIAbilityContext,this.storageName,hadLocalData);}catch{this.notice='权益暂不可用，基础记账和原有数据仍可使用';}await this.store.open(this.getUIContext().getHostContext() as common.UIAbilityContext); this.proEnabled=this.pro.enabled;this.proHolder=this.pro.enabled?this.pro.source:''; this.refresh(); this.nasURL=this.store.connection?.baseURL||'';this.uiPrefs=await preferences.getPreferences(this.getUIContext().getHostContext() as common.UIAbilityContext,{name:this.storageName==='ledger-v1'?'ui-settings':'ui-settings-'+this.storageName});await this.loadPrivacy();this.reduceMotion=await this.uiPrefs.get('reduce-motion',false) as boolean;this.learningEnabled=await this.uiPrefs.get('learning-enabled',true) as boolean;this.loaded=true;this.investmentAccount=this.availableAccounts().find((r:LedgerRecord)=>str(r,'kind')==='INVESTMENT'&&str(r,'currency')==='CNY')?.entity_id||'';this.importAccount=this.availableAccounts()[0]?.entity_id||'';if(this.storageName==='ledger-v1')await this.loadTools();await this.checkCapture();this.incomingChanged();await this.testHoldingReview();const synthetic=AppStorage.get<string>('guizhangTestImportText');if(this.context().applicationInfo.debug&&this.storageName.startsWith('test-')&&synthetic){AppStorage.set('guizhangTestImportText','');this.importParsed=parseImport(inspectImport(synthetic));this.importItems=[];this.importMappings={};this.rebuildImport();this.navigate('核对导入');} }
    catch (e) { this.error=(e as Error).message || '账本无法加载，原数据已保留'; }
    if(this.loaded){
      this.personalStore=this.store;this.familyBooks=new FamilyBooks(this.storageName,this.nas);await this.nas.trust.open(this.context());
      try{await this.familyBooks.load();this.familyProfile=this.familyBooks.profile;}catch(e){this.familyInfo=(e as Error).message;}
      await this.loadSyncStatus();await this.loadReminderSetting();this.reminderCommandChanged();
      this.ballTrial=this.context().applicationInfo?.debug===true;
      if(this.ballTrial){
        try{
          const minutes=await this.uiPrefs?.get('ball-minutes',10) as number;
          const single=await this.uiPrefs?.get('ball-single',false) as boolean;
          const options=ballOptions(this.ballTrial,minutes,single);
          this.ballMinutes=options.minutes;this.ballSingle=options.single;
        }catch{this.ballMinutes=10;this.ballSingle=false;}
      }
      this.ballDetails=!this.privacyEnabled&&(await this.uiPrefs?.get('ball-details',false))===true;
      this.captureAutoReview=await this.uiPrefs?.get('capture-auto-review',true) as boolean;
      this.importProgressEnabled=await this.uiPrefs?.get('import-progress-enabled',false) as boolean;
      await quickCapture.bind(this.context(),this.store.storageNamespace);this.captureReady=true;this.routeShortcut();this.incomingChanged();
    }
  }
  canEditBill(row:LedgerRecord):boolean{return familyEditable(this.displayLedger,row,this.activeFamilyID?this.familyProfile?.memberID||'missing':'');}
  async connectFamily(join:boolean):Promise<void>{await this.run(async()=>{
    if(join)await this.familyBooks.join(this.personalStore,this.nasURL,this.familyCode);else await this.familyBooks.connect(this.personalStore);
    this.familyProfile=this.familyBooks.profile;this.familyCode='';this.familyInfo='家庭已连接。个人历史保留在个人空间，不会自动上传到家庭账本。';
    if(!this.activeFamilyID){this.store=this.personalStore;this.nasURL=this.store.connection?.baseURL||'';await this.loadSyncStatus();}
  });}
  async switchSpace(id:string,destination:string='账本'):Promise<void>{await this.run(async()=>{
    this.captureReady=false;this.pendingScreens=[];this.captureReviewID='';this.captureSnapshot=undefined;
    this.postedMatches=[];this.repeatSelection=undefined;this.postedEditVersion='';
    await importLiveProgress.stop();await receiptLiveView.stop();await quickCapture.stop();
    const next=id?await this.familyBooks.openShared(this.context(),id):this.personalStore;
    this.resetTracker();this.trackingScope='';this.trackingPlans=[];
    this.clearSaving();this.savingScope='';this.savingGoals=[];
    this.store=next;this.activeFamilyID=id;this.ledgerID=next.ledger.active('ledger')[0]?.entity_id||'L1';
    this.resetReview();this.statsCategory='';this.billLimit=100;this.importParsed=undefined;this.importItems=[];this.importMappings={};this.importResult='';
    this.categoryParent='';this.editID='';this.pendingID='';this.lastImage='';this.imageDigest='';this.lastHoldingImage='';this.holdingRows=[];this.holdingSelected=[];this.holdingImages=[];this.holdingGroupsState=[];this.announcementReviews=[];this.repoCandidates=[];this.bulkIDs=[];this.dividendEditing=undefined;this.repoEditing=undefined;
    this.transferID='';this.tradeID='';this.budgetDraft();this.ruleDraft();this.accountEditID='';this.categoryEditID='';
    this.nasURL=next.connection?.baseURL||'';this.pairCode='';this.importBatchID='';await this.loadSyncStatus();this.refresh();this.importAccount=this.availableAccounts()[0]?.entity_id||'';this.investmentAccount=this.availableAccounts().find((a:LedgerRecord)=>str(a,'kind')==='INVESTMENT')?.entity_id||'';
    await quickCapture.bind(this.context(),next.storageNamespace);this.captureReady=true;this.incomingChanged();
    await this.loadReminderSetting();this.familyInfo=id?'当前为家庭账本：所有成员可查看，只能修改自己记录的账单。':'当前为个人账本，家庭账单不会计入这里的统计。';this.navigate(destination,true);
  });}
  reminderCommandChanged():void{
    if(this.privacyBlocked||!this.reminderOpen||!this.loaded||this.busy||this.transitioning)return;const uri=this.reminderOpen;this.reminderOpen='';
    if(uri==='guizhang://reminder-probe'){this.navigate('周期提醒');return;}
    try{const scope=decodeURIComponent(uri.slice('guizhang://scheduled-reminder/'.length).split('/')[0]);
      if(scope===this.dataNamespace()){this.navigate('周期提醒');return;}
      const own=this.storageName+'|'+(this.personalStore.connection?.baseURL||'offline');if(scope===own){this.switchSpace('','周期提醒');return;}
      const shared=this.familyProfile?.shared.find((s:FamilySpace)=>this.storageName+'|'+s.baseURL===scope);if(shared){this.switchSpace(shared.spaceID,'周期提醒');return;}
      this.toast('提醒对应的连接已变化，请切换账本查看到期事项');
    }catch{this.toast('提醒入口已过期，请在应用内查看');}
  }
  @State openingPanel:boolean=false;
  pairedSession():PanelSession{
    if(!this.personalStore.ready||!this.store.ready)throw new Error('请等待账本加载完成');
    return {
      personal:{link:this.personalStore.connection,origin:this.personalStore.ledger.state.origin,member:this.personalStore.ledger.familyMemberID},
      current:{link:this.store.connection,origin:this.store.ledger.state.origin,member:this.store.ledger.familyMemberID},
      activeID:this.activeFamilyID,profile:this.familyBooks.profile,pairedAddress:this.pairedAddress,shownAddress:this.nasURL
    };
  }
  async previewOwnFamily():Promise<void>{
    await this.run(async()=>{
      if(!this.activeFamilyID||!this.captureAppForeground||this.page!=='家庭账本')return;
      const session=this.pairedSession(),ledger=this.store.ledger,book=this.ledgerID;
      const preview=ownFamilyFile(session,ledger,book);
      const summary=(preview.count?'本人 '+preview.count+' 笔 · '+preview.first+' 至 '+preview.last:'当前账本暂无可导出的本人流水')+
        (preview.unassigned?'\n归属未确认 '+preview.unassigned+' 笔，已跳过。请同步后再核对。':'')+
        (preview.invalid?'\n另有 '+preview.invalid+' 笔格式异常，已跳过。':'');
      if(!preview.count){
        await this.protectedDialog({title:'本人流水范围',message:summary,buttons:[{text:'知道了',color:'#2868D8'}]});
        return;
      }
      const result=await this.protectedDialog({title:'导出本人记录的流水？',
        message:ledger.name('ledger',book)+'\n'+summary+'\n仅导出本机当前家庭账本的交易时间、收支、金额、商户、备注和文件内退款关联。CSV 为明文，请妥善保管。不会迁移或删除原账。',
        buttons:[{text:'取消',color:'#697382'},{text:'导出 CSV',color:'#2868D8'}]});
      if(result.index!==1||this.privacyBlocked||!this.captureAppForeground||this.page!=='家庭账本')return;
      if(this.activeFamilyID!==session.activeID||this.ledgerID!==book||this.store.ledger!==ledger||
        ownFamilyFile(this.pairedSession(),ledger,book).csv!==preview.csv)
        throw new Error('家庭账本已变化，请重新核对');
      if(await exportText(this.context(),'归账-本人流水-'+Date.now()+'.csv',preview.csv))this.toast('已导出本人流水 '+preview.count+' 笔');
    });
  }
  async openPairedPanel(spaceID:string,invite:boolean=false):Promise<void>{
    if(this.openingPanel||this.busy||this.transitioning||!this.loaded||this.privacyBlocked||!this.captureAppForeground)return;
    if(this.page!=='NAS 同步'&&this.page!=='家庭账本')return;
    this.openingPanel=true;
    try{
      const session=this.pairedSession();
      if(invite){
        const url=invitePanelURL(session);
        try{await this.context().openLink(url);}catch{throw new Error('无法打开 NAS 面板，请检查系统浏览器');}
      }else await openPanel(session,spaceID,(url:string):Promise<void>=>this.context().openLink(url));
    }catch(e){this.toast((e as Error).message||'请核对当前已配对的 NAS 连接');}
    finally{this.openingPanel=false;}
  }
  async readSnapshots():Promise<void>{
    await this.run(async()=>{
      const store=this.store,link=store.connection;
      this.snapshotsLoaded=false;this.snapshotItems=[];
      if(!link||link.baseURL!==this.nasURL.trim()||link.deviceID!==store.ledger.state.origin)throw new Error('请先确认配对地址和设备身份');
      const result=await this.nas.snapshots(link);
      if(store!==this.store||link!==store.connection||link.baseURL!==this.nasURL.trim())throw new Error('连接已变化，请重新读取快照');
      this.snapshotItems=result;this.snapshotsLoaded=true;
    });
  }
  @Builder snapshotPanel(){
    Column({space:12}){
      Text((this.activeFamilyID?'家庭':'个人')+'空间 · NAS 管理').fontSize(18).fontWeight(FontWeight.Medium)
      if(this.pairedAddress.startsWith('https://')){
        Button('在浏览器查看').quietButton().width('100%').enabled(!this.busy&&!this.openingPanel).onClick(()=>this.openPairedPanel(this.activeFamilyID))
        this.hint('打开当前空间的面板，需在浏览器自行验证。不会传递配对凭据或导入的证书。')
      }else{this.hint('在浏览器查看面板需使用 HTTPS 配对地址。')}
      Divider().color($r('app.color.divider'))
      Text('NAS 快照').fontSize(16).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
      this.hint('只查看已有快照的名称、大小和时间，不会新建、下载或恢复。')
      Button('刷新快照列表').quietButton().width('100%').enabled(!this.busy).onClick(()=>this.readSnapshots())
      if(this.snapshotsLoaded){
        if(!this.snapshotItems.length){this.hint('当前空间暂无快照')}
        ForEach(this.snapshotItems,(v:SnapshotInfo)=>{
          Column({space:4}){
            Text(v.name).fontSize(13).fontColor($r('app.color.ink')).width('100%')
            Text(dateText(v.created_at)+' · '+Math.ceil(v.size/1024)+' KB').fontSize(13).fontColor($r('app.color.soft')).width('100%')
          }.width('100%')
        },(v:SnapshotInfo)=>v.name)
      }
    }.glassPanel()
  }
  async checkOrSyncFamily(write:boolean):Promise<void>{
    await this.run(async()=>{
      const profile=this.familyBooks.profile;
      if(!profile||!this.personalStore.ready)throw new Error('请先连接家庭账本');
      const targets=familyTargets(profile,this.personalStore.connection);
      checkTarget(targets[0],this.personalStore.connection,this.personalStore.ledger.state.origin,this.personalStore.ledger.familyMemberID);
      if(write){
        const choice=await this.protectedDialog({title:'同步所有空间？',
          message:'个人账本和 '+(targets.length-1)+' 个家庭空间将分别上传待同步改动并接收更新。个人流水不会分享到家庭，当前空间保持不变。',
          buttons:[{text:'取消',color:'#697382'},{text:'分别同步',color:'#2864CA'}]});
        if(choice.index!==1)return;
      }
      this.familyInfo=write?'正在分别同步个人与家庭空间…':'正在检查各空间的访问权限…';
      const report=await runFamilyTargets(targets,async(target:FamilyTarget):Promise<string>=>{
        if(!write){
          // Authenticated, read-only. /family/connections would allocate another device.
          await this.nas.snapshots(target.link);return '连接正常';
        }
        const book=!target.id?this.personalStore:
          (this.activeFamilyID===target.id?this.store:await this.familyBooks.openShared(this.context(),target.id));
        checkTarget(target,book.connection,book.ledger.state.origin,book.ledger.familyMemberID);
        const baseline=book.ledger.clone();
        const counts:SyncCounts={pushed:0,pulled:0,retried:false};
        const synced=await this.nas.synchronize(baseline,target.link,counts);
        await book.update((l:Ledger)=>l.acceptSync(synced,baseline));
        const at=Date.now();
        const key='nas-last-'+importHash(this.storageName+'|'+target.link.baseURL+'|'+target.link.deviceID);
        try{await this.uiPrefs?.put(key,at);await this.uiPrefs?.flush();}catch{}
        if(book===this.store)this.syncInfo='上次成功同步 · '+dateText(at);
        return '上传 '+counts.pushed+' 项，接收 '+counts.pulled+' 项';
      });
      this.familyInfo=report.messages.join('\n');
      if(write)diagnostics.record('nas_sync',report.failed?'failed':'ok',0,report.succeeded);
      this.toast(report.failed?'有 '+report.failed+' 个空间未完成，原数据保留':write?'各空间同步完成':'连接检查完成');
    });
  }
  @Builder familyPage(){
    this.header('家庭账本',true)
    Column({space:14}){
      Row({space:12}){
        Column(){this.uiGlyph(this.activeFamilyID?'people':'lock',22,$r('app.color.brand'))}
          .width(42).height(42).backgroundColor($r('app.color.brand_soft')).borderRadius(15).justifyContent(FlexAlign.Center)
        Column({space:5}){
          Text(this.activeFamilyID?'当前 · 家庭账本':'当前 · 个人账本').fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
          Text(this.displayLedger.name('ledger',this.ledgerID)).fontSize(13).fontColor($r('app.color.soft')).maxLines(1)
        }.alignItems(HorizontalAlign.Start).layoutWeight(1)
      }.width('100%')
      Text(this.familyInfo).fontSize(13).fontColor($r('app.color.soft')).lineHeight(21).width('100%')
      if(this.activeFamilyID){Button('使用个人账本').quietButton().width('100%').onClick(()=>this.switchSpace(''))}
      if(this.familyProfile){
        Text('我的身份 · '+this.familyProfile.memberName).fontSize(14).fontColor($r('app.color.soft'))
        if(this.familyProfile.pendingPersonal){Button('继续完成家庭连接').actionButton().width('100%').onClick(()=>this.connectFamily(false))}
        else{
          ForEach(this.familyProfile.shared,(s:FamilySpace)=>{
            Column({space:8}){
              Button((this.activeFamilyID===s.spaceID?'正在使用 · ':'切换至 · ')+s.name).quietButton().width('100%').enabled(this.activeFamilyID!==s.spaceID).onClick(()=>this.switchSpace(s.spaceID))
              if(s.baseURL.startsWith('https://')){
                Button('在浏览器查看').quietButton().height(40).fontSize(14).width('100%').backgroundColor(Color.Transparent)
                  .enabled(!this.busy&&!this.openingPanel).onClick(()=>this.openPairedPanel(s.spaceID))
              }
            }.width('100%')
          },(s:FamilySpace)=>s.spaceID+'|'+this.activeFamilyID)
          if(canInviteFromPanel(this.familyProfile)){
            Button('去 NAS 面板邀请成员').id('family-invite-panel').quietButton().width('100%')
              .enabled(!this.busy&&!this.openingPanel).onClick(()=>this.openPairedPanel('',true))
            this.hint('在浏览器完成面板验证后，填写成员昵称并生成一次性邀请码。')
          }
          this.hint(this.familyProfile.rootURL.startsWith('https://')?'查看家庭面板需在浏览器自行验证，不会切换当前账本或传递配对凭据。':'在浏览器查看面板需使用 HTTPS 配对地址。')
        }
      }
    }.glassPanel()
    if(this.familyProfile&&!this.familyProfile.pendingPersonal){
      Column({space:12}){
        Button('立即同步全部账本').actionButton().width('100%').enabled(!this.busy).onClick(()=>this.checkOrSyncFamily(true))
        Button('检查家庭连接').quietButton().width('100%').enabled(!this.busy).onClick(()=>this.checkOrSyncFamily(false))
        this.hint('检查连接只查询快照列表，不上传账单。')
        if(this.activeFamilyID){
          Divider().color($r('app.color.divider'))
          Button('预览并导出本人流水').id('family-own-export').quietButton().width('100%')
            .enabled(!this.busy&&!this.openingPanel).onClick(()=>this.previewOwnFamily())
          this.hint('只包含当前家庭账本中已确认由你记录的有效流水。未确认归属的记录和其他成员的流水不会导出。')
        }
      }.glassPanel().margin({top:14})
    }
    if(!this.familyProfile){
      this.section('连接家庭')
      Column({space:14}){
        this.input({label:'NAS 首页地址',value:this.nasURL,change:(v:string)=>this.nasURL=v})
        if(this.personalStore.connection){Button('连接已有家庭').actionButton().width('100%').onClick(()=>this.connectFamily(false))}
        else{this.input({label:'家庭邀请码',value:this.familyCode,change:(v:string)=>this.familyCode=v});Button('加入家庭').actionButton().width('100%').onClick(()=>this.connectFamily(true))}
        this.hint('在 NAS 面板创建家庭并生成邀请码。加入后，成员只能修改或删除自己记录的家庭账单。')
      }.glassPanel()
    }
    this.hint('切换空间后，账户、分类和统计随之切换。「立即同步」只同步当前空间。')
  }
  @State overviewDay:string=dateText(Date.now()).slice(0,10);
  foregroundChanged():void {
    if(this.captureAppForeground)this.privacyReturning();else this.privacyLeaving();
    if(!this.captureAppForeground)this.imageRevision++;
    if(this.captureAppForeground){
      const today=dateText(Date.now()).slice(0,10);
      if(this.month===this.overviewDay.slice(0,7)&&this.page==='账本'&&!this.calendarOpen)this.month=today.slice(0,7);
      this.overviewDay=today;
    }
    quickCapture.ballVisibilityChanged(this.captureAppForeground);
    if(this.captureAppForeground)this.routeShortcut();
    if(this.loaded&&this.captureAppForeground&&this.page==='截屏与实况窗')this.checkCapture().catch(()=>{});
    this.incomingChanged();
  }
  refreshQueue():void {
    this.pendingScreens=this.captureReady?quickCapture.pendingItems(this.store.storageNamespace):[];
    this.capturePendingCount=this.pendingScreens.length;
  }
  incomingChanged():void {
    this.refreshQueue();this.hasIncoming=!!this.incomingImageURI||!!this.incomingCapturedReceipt||this.capturePendingCount>0;
    this.maybeAutoReview().catch(()=>{});
  }
  async maybeAutoReview():Promise<void>{
    if(this.quickStarted||this.privacyBlocked||this.shortcutCommand)return;
    if(!this.captureReady||!this.loaded||this.busy||this.transitioning||this.captureOpening||!this.captureAppForeground)return;
    const selection=quickCapture.takeBallReview(this.store.storageNamespace);
    const requested=selection.id;
    const tab=this.isTab(this.page);
    if(this.privacyBlocked||this.incomingImageURI||this.incomingCapturedReceipt)return;
    if(requested||selection.posted){
      if(!tab&&!canShowQuickEntry(this.page)){
        this.toast(selection.posted?'已记过，当前页面不会被替换':'已保留待核对，当前页面不会被替换');return;
      }
    }else if(!this.captureAutoReview||!tab)return;
    if(selection.posted){
      this.captureOpening=true;
      try{
        const rows=savedCaptureRows(this.store.ledger,selection.posted);
        await this.reviewPosted(rows,!exactSavedCapture(rows,selection.posted,this.ledgerID));
      }
      finally{this.captureOpening=false;}
      return;
    }
    const items=quickCapture.pendingItems(this.store.storageNamespace);
    const pending=requested?items.find((v:CaptureItem)=>v.id===requested):pendingForReview(items,this.seenCaptures(),Date.now(),this.ledgerID);
    if(!pending)return;
    this.captureOpening=true;this.notePresented(pending.id);
    try{
      const rows=savedCaptureRows(this.store.ledger,pending.receipt);
      if(!requested&&canClearPosted(pending,rows,this.ledgerID)){
        await quickCapture.acknowledgeSelected(this.store.storageNamespace,[pending]);
        this.toast('这笔截图账单已经记录，未重复入账');this.incomingChanged();
      }else if(!requested&&rows.length){
        this.toast('有相似账单，已保留在待核对，请逐笔查看');
      }
      else await this.openIncoming(pending);
    }finally{this.captureOpening=false;}
  }
  private captureCheck:number=0;
  async checkCapture():Promise<void>{
    const check=++this.captureCheck;
    const access=await quickCapture.access(this.context());
    if(check!==this.captureCheck)return;
    this.captureAccess=access;
    const status=await receiptLiveView.status();
    if(check===this.captureCheck)this.liveStatus=status;
  }
  async requestScreenAccess():Promise<void>{
    try{await quickCapture.requestCapture(this.context());}finally{await this.checkCapture();}
  }
  incomingLabel():string {
    if(!this.incomingImageURI&&!this.incomingCapturedReceipt){
      if(this.page==='截屏与实况窗'||this.page==='待核对')return '';
      if(this.page!=='记一笔'||!this.captureReviewID){
        if(!pendingForReview(this.pendingScreens,this.seenCaptures(),Date.now(),this.ledgerID))return '';
      }else if(!this.pendingScreens.some((i:CaptureItem)=>i.id!==this.captureReviewID&&i.ledgerID===this.ledgerID))return '';
    }
    return captureBanner(this.page==='记一笔'&&!!this.captureReviewID,this.capturePendingCount,!!this.incomingImageURI);
  }
  async openIncoming(preferred?:CaptureItem):Promise<void>{
    if(this.busy||this.transitioning||!this.loaded)return;
    const excluding=this.page==='记一笔'?this.captureReviewID:'';
    if(excluding&&!quickCapture.pending(excluding)&&!this.incomingImageURI&&!this.incomingCapturedReceipt)return;
    if(this.page==='记一笔'){
      const choice=await this.protectedDialog({title:'核对新的截图？',message:'当前正在编辑的内容将被替换。取消可继续编辑，收到的截图会保留在入口中。',buttons:[{text:'继续编辑',color:'#697382'},{text:'核对新截图',color:'#2868D8'}]});if(choice.index!==1)return;
    }
    await this.run(async()=>{await receiptLiveView.stop();
      const uri=this.incomingImageURI;const captured=this.incomingCapturedReceipt;
      // Consume before starting; a newer incoming share is never cleared by this older request.
      const fresh=!excluding&&!preferred&&!uri&&!captured?pendingForReview(this.pendingScreens,this.seenCaptures(),Date.now(),this.ledgerID):undefined;
      const target=preferred||fresh;
      if(!target&&!excluding&&!uri&&!captured)return;
      const pending=target?quickCapture.selected(this.store.storageNamespace,target):((uri||captured)?undefined:
        quickCapture.pendingItems(this.store.storageNamespace).find((i:CaptureItem)=>i.id!==excluding&&i.ledgerID===this.ledgerID));
      if(pending){
        await this.reviewPendingSnapshot(pending);
      }
      else if(captured){
        this.incomingCapturedReceipt='';
        const receipt=JSON.parse(captured) as Receipt,saved=savedCaptureRows(this.store.ledger,receipt);
        if(saved.length)await this.reviewPosted(saved,!exactSavedCapture(saved,receipt,this.ledgerID));else await this.reviewIncomingReceipt(receipt);
      }
      else if(uri){if(await this.readBillImage(uri,true))diagnostics.record('shared_image','ok',0,1);}
      this.incomingChanged();
    });
  }
  reviewOptions():string{return JSON.stringify([this.tags,this.excludeBudget,this.categoryUserChosen,this.editorAutomatic,this.amountPanel]);}
  currentReviewDraft():Draft{return {id:this.editID||this.pendingID,amount:this.amount,direction:this.entryDirection,merchant:this.merchant,note:this.note,occurredAt:parseDate(this.time),accountID:this.accountID,categoryID:this.categoryID,ledgerID:this.ledgerID,externalKey:this.externalKey,evidenceKey:this.evidenceKey,currencyConversionJson:this.fxJson,currencyReviewRequired:this.fxRequired};}
  async showReceiptCard():Promise<void>{if(this.privacyEnabled||this.privacyBlocked){this.toast('隐私锁开启时仅支持在归账内核对');return;}await this.run(async()=>{if(!this.editorAutomatic||this.editID)throw new Error('仅对当前待核对的识别账单使用实况窗');const draft=this.currentReviewDraft();this.store.ledger.clone().save(draft);await receiptLiveView.show(draft,this.categoryLabel(this.categoryID),this.reviewOptions());this.toast('已提交系统，请查看实况窗；2 分钟后结束');});}
  cardCommandChanged():void {
    if(!this.receiptCardCommand)return;const raw=this.receiptCardCommand;this.receiptCardCommand='';
    if(this.privacyBlocked||this.privacyEnabled)return;
    try{const parts=JSON.parse(raw) as string[];if(this.busy)return;if(parts[0]==='probe'){if(this.loaded&&!this.transitioning&&receiptLiveView.matchesProbe(parts[1]))receiptLiveView.stop().then(()=>this.navigate('截屏与实况窗')).catch(()=>{});return;}if(!this.loaded||this.transitioning||!receiptLiveView.matches(parts[1],this.currentReviewDraft(),this.reviewOptions())){this.toast('卡片已过期或账单已修改，请在应用内重新核对');receiptLiveView.stop().catch(()=>{});return;}
      if(parts[0]==='confirm'){this.save();}else{this.navigate('记一笔');this.toast('可修改金额、分类和账户后确认');}
    }catch{this.toast('卡片已失效，请重新核对');}
  }
  async openCaptureBall():Promise<void>{
    await this.run(async()=>{
      if(this.cloudOnly)throw new Error('仅云端模式下请使用截图分享；闪控球仅在本机识别，不会自动上传屏幕');
      const options=ballOptions(this.ballTrial,this.ballMinutes,this.ballSingle);
      await quickCapture.start(this.context(),options.minutes,options.single,{
        ledgerID:this.ledgerID,
        details:this.ballDetails&&!this.privacyEnabled,
        saved:(r:Receipt):boolean=>exactSavedCapture(savedCaptureRows(this.store.ledger,r),r,this.ledgerID),
        similar:(r:Receipt):boolean=>captureAlreadySaved(this.store.ledger,r),
        category:(r:Receipt):string=>{
          const account=this.receiptAccount(r);
          const id=account?.entity_id||(r.direction==='INCOME'||r.account?'':this.availableAccounts()[0]?.entity_id||'');
          const decision=this.receiptDecision(r,id);
          return decision.needsReview||!decision.categoryId?'':this.categoryLabel(decision.categoryId);
        }
      });
      if(!quickCapture.checkBallTime())return;
      if(this.ballTrial){
        try{
          await this.uiPrefs?.put('ball-minutes',options.minutes);
          await this.uiPrefs?.put('ball-single',options.single);
          await this.uiPrefs?.flush();
        }catch{this.toast('本次已开启，下次请重新选择');return;}
      }
      if(quickCapture.checkBallTime())this.toast((options.single?'单击':'双击')+'闪控球识别 · '+(options.minutes===0?'手动关闭':ballDurationText(options.minutes)+'后关闭'));
    });
  }
  @Builder ballSettings(){
    Column({space:13}){
      Row(){
        Text('闪控球').fontSize(20).fontWeight(FontWeight.Medium).layoutWeight(1)
        Text(this.captureBallActive?'已开启':'未开启').fontSize(14).fontColor(this.captureBallActive?$r('app.color.brand'):$r('app.color.soft'))
      }.width('100%')
      Text(ballAvailability(this.captureAccess,this.captureBallActive,this.ballSingle)).fontSize(14).fontColor($r('app.color.soft')).width('100%')
      if(this.ballTrial){
        Text('识别方式').fontSize(15).width('100%')
        Row({space:8}){
          Button('双击').ballChoiceStyle(!this.ballSingle)
            .accessibilityText('双击'+(!this.ballSingle?'，已选':'')).enabled(!this.busy&&!this.captureBallActive&&!this.captureTaskActive)
            .onClick(()=>{this.ballSingle=false;})
          Button('单击').ballChoiceStyle(this.ballSingle)
            .accessibilityText('单击'+(this.ballSingle?'，已选':'')).enabled(!this.busy&&!this.captureBallActive&&!this.captureTaskActive)
            .onClick(()=>{this.ballSingle=true;})
        }.width('100%')
        Text('开启时长').fontSize(15).width('100%')
        Row({space:8}){
          Button('10 分钟').ballChoiceStyle(this.ballMinutes===10)
            .accessibilityText('10 分钟'+(this.ballMinutes===10?'，已选':'')).enabled(!this.busy&&!this.captureBallActive&&!this.captureTaskActive)
            .onClick(()=>{this.ballMinutes=10;})
          Button('30 分钟').ballChoiceStyle(this.ballMinutes===30)
            .accessibilityText('30 分钟'+(this.ballMinutes===30?'，已选':'')).enabled(!this.busy&&!this.captureBallActive&&!this.captureTaskActive)
            .onClick(()=>{this.ballMinutes=30;})
        }.width('100%')
        Row({space:8}){
          Button('1 小时').ballChoiceStyle(this.ballMinutes===60)
            .accessibilityText('1 小时'+(this.ballMinutes===60?'，已选':'')).enabled(!this.busy&&!this.captureBallActive&&!this.captureTaskActive)
            .onClick(()=>{this.ballMinutes=60;})
          Button('手动关闭').ballChoiceStyle(this.ballMinutes===0)
            .accessibilityText('手动关闭'+(this.ballMinutes===0?'，已选':'')).enabled(!this.busy&&!this.captureBallActive&&!this.captureTaskActive)
            .onClick(()=>{this.ballMinutes=0;})
        }.width('100%')
      }
      Row({space:12}){
        Text('显示账单摘要').fontSize(16).layoutWeight(1).fontColor($r('app.color.ink'))
        Toggle({type:ToggleType.Switch,isOn:this.ballDetails}).id('ball-details-toggle').selectedColor($r('app.color.brand'))
          .enabled(!this.busy&&!this.captureBallActive&&!this.privacyEnabled).onChange((value:boolean)=>{
            if(this.captureBallActive||this.privacyEnabled)return;
            this.ballDetails=value;
            try{this.uiPrefs?.putSync('ball-details',value);this.uiPrefs?.flush().catch(()=>this.toast('本次选择暂未保存'));}
            catch{this.toast('本次选择暂未保存');}
          })
      }.width('100%')
      Text((this.privacyEnabled?'隐私锁已隐藏金额、商户和分类。':this.ballDetails?'闪控球可显示金额和分类，点开查看商户。':'默认隐藏金额、商户和分类。')+
        (this.ballSingle?'单击':'双击')+'识别后留在当前应用，5 秒内点摘要核对，确认后才入账。'+
        (this.ballMinutes===0?'本次不定时关闭。切换空间、系统回收或应用重启后需重新开启。':ballDurationText(this.ballMinutes)+'后自动关闭。'))
        .fontSize(14).fontColor($r('app.color.soft')).width('100%')
      if(this.captureBallState){Text(this.captureBallState).fontSize(14).fontColor($r('app.color.soft')).width('100%')}
      if(this.captureBallActive){
        Button('关闭闪控球').quietButton().width('100%').enabled(!this.busy).onClick(()=>this.run(async()=>{await quickCapture.stop();this.toast('闪控球已关闭');}))
      }else{
        Button('开启闪控球').actionButton().width('100%')
          .enabled(!this.busy&&!this.captureTaskActive&&this.captureAccess.api>=21&&this.captureAccess.ballGranted&&this.captureAccess.captureGranted&&this.captureAccess.ballSupported&&!this.cloudOnly&&this.capturePendingCount<5)
          .onClick(()=>this.openCaptureBall())
        if(this.capturePendingCount>=5){this.hint('已有 5 笔待核对，请先处理。')}
      }
    }.glassPanel().margin({top:16})
  }
  refresh(): void { this.displayLedger=this.store.ledger;this.rows=this.displayLedger.transactions(); }
  toast(text: string): void { if(this.privacyBlocked)return;try { this.getUIContext().getPromptAction().showToast({message:text}); } catch {} }
  navigate(page:string,back:boolean=false):void {
    if(this.transitioning||this.page===page)return;
    if(this.page==='记一笔')this.closeVouchers();
    this.revealDock();this.calendarOpen=false;
    if(this.page==='记一笔'&&this.isTab(page)){this.lastImage='';this.imageDigest='';}
    if(this.isTab(this.page)&&!this.isTab(page))this.topReturn=this.page;
    if(this.page==='资产'&&['投资持仓','账户转账'].includes(page))this.fromAssets=true;
    else if(this.isTab(this.page))this.fromAssets=false;
    this.quoteRevision++;
    if(page==='投资持仓'){
      this.quoteMessage='';
      const revision=this.quoteRevision;
      this.loadQuotePreference(revision,this.page!=='手动报价').catch(()=>{});
    }
    if(page==='账本管理'){this.bookEditID='';this.bookName='';}
    if(page==='诊断与反馈'){this.refreshDiagnostics();}
    if(page==='预算'&&this.page!=='分类'){this.budgetMonth=this.page==='账本'?this.month:chinaDay().slice(0,7);this.budgetDraft();}
    if(page==='回收站'){this.recycleKind='txn';this.recycleQuery='';this.recycleLimit=25;}
    if(page==='分类规则'&&this.page!=='分类')this.ruleDraft();
    if(page==='截屏与实况窗'||page==='快捷记账')this.checkCapture().catch(()=>{});
    if(page==='投资持仓'&&!this.availableAccounts().some((a:LedgerRecord)=>a.entity_id===this.investmentAccount))this.investmentAccount=this.availableAccounts().find((a:LedgerRecord)=>str(a,'kind')==='INVESTMENT'&&str(a,'currency')==='CNY')?.entity_id||'';
    this.tabChange=this.isTab(this.page)&&this.isTab(page);
    this.navDirection=this.tabChange?(this.dockIndex(page)>this.dockIndex(this.page)?1:-1):back?-1:1;
    this.getUIContext().getFocusController().clearFocus();
    this.rememberTab();
    const token=++this.navigationToken;
    this.transitioning=!this.reduceMotion;
    const finish=():void=>{
      if(token!==this.navigationToken||!this.transitioning)return;
      this.transitioning=false;
      const next=this.queuedTab;
      this.queuedTab='';
      this.reminderCommandChanged();
      this.maybeAutoReview().catch(()=>{});
      if(next&&this.page===page&&!this.transitioning&&!this.blindPending)this.selectTab(next);
    };
    if(this.reduceMotion){this.page=page;return;}
    this.getUIContext().animateTo({duration:this.tabChange?210:260,curve:curves.cubicBezierCurve(0.2,0,0.2,1),onFinish:finish},()=>{
      this.page=page;
    });
    // Some devices skip onFinish when replacing a page without animatable
    // properties. Never leave every guarded action locked after navigation.
    if(this.transitioning)setTimeout(finish,420);
  }
  onBackPress(): boolean {
    if(this.privacyBlocked){if(this.blindWriting){this.clearBlindFields();this.privacyHint='';return true;}return false;}
    if(this.privateConfirmShown){this.closePrivateDialog(-1);return true;}
    if(this.protectedClock){this.protectedClock=false;return true;}
    if(this.privacyBusy){this.devicePrivacy.cancel();return true;}
    if(this.transitioning)return true;
    if(this.holdingTotal>0){this.cancelHoldingImport();return true;}
    if(this.busy){this.imageRevision++;this.cloud.cancel();return true;}
    if(this.page==='账本'&&this.calendarOpen){this.calendarOpen=false;return true;}
    if(this.page==='已记账单'){this.postedMatches=[];this.navigate(this.postedOrigin,true);return true;}
    if(this.page==='历史流水'){this.resetReview();this.navigate('账本',true);return true;}
    if(this.page==='核对退款'){this.navigate('历史流水',true);return true;}
    if(this.page==='记一笔'&&this.voucherPreview){this.voucherPreview='';return true;}
    if(this.page==='记一笔'&&this.amountPanel){this.amountPanel=this.amountPanel==='original'?'fx':'';return true;}
    if(this.extraBack())return true;
    if(this.page==='分类'||this.page==='分类管理'){
      if(this.categoryCreating){this.categoryCreating=false;this.newCategory='';this.categoryNewIcon='';return true;}
      if(this.categoryQuery){this.categoryQuery='';this.getUIContext().getFocusController().clearFocus();return true;}
      if(this.categoryParent){this.drillCategory('');return true;}
    }
    if(this.page==='分类'){this.navigate(this.categoryOrigin,true);return true;}
    if(this.page==='账户选择'){this.navigate('记一笔',true);return true;}
    if(this.page==='分类明细'||this.page==='记账日历'){this.navigate('统计',true);return true;}
    if(['分类管理','账户管理','回收站','待核对','导出与备份','NAS 同步','家庭账本'].includes(this.page)){this.navigate('设置',true);return true;}
    if(this.page==='记一笔'){receiptLiveView.stop().catch(()=>{});this.navigate(this.editReturn,true);return true;}
    return false;
  }
  filtered(): LedgerRecord[] {
    const key=JSON.stringify([this.ledgerID,this.month,this.period,this.displayLedger.state.clock]);if(this.filterLedger===this.displayLedger&&this.filterKey===key)return this.filterCache;this.filterLedger=this.displayLedger;this.filterKey=key;
    this.filterCache=this.rows.filter((r:LedgerRecord)=>{
      const date=dateText(num(r,'occurred_at'));
      return str(r,'ledger_id')===this.ledgerID && date.startsWith(this.period==='年'?this.month.slice(0,4):this.month);
    });return this.filterCache;
  }
  categoryLabel(id: string): string {
    const cat=this.displayLedger.find('category',id);
    return cat && !cat.deleted && str(cat,'ledger_id')===this.ledgerID ? this.displayLedger.categoryPath(cat) : '未分类';
  }
  async reviewPosted(rows:LedgerRecord[],uncertain:boolean=false):Promise<void>{
    if(!this.loaded||this.privacyBlocked||!this.captureAppForeground||this.transitioning)return;
    const book=this.ledgerID,space=this.store;
    const sameBook=rows.filter((r:LedgerRecord)=>str(r,'ledger_id')===book);
    if(!sameBook.length){
      this.toast(rows.length?'其他账本有匹配记录，请切换账本查看':'原账单已变化，请重新核对');return;
    }
    // Nothing from the OCR replaces the saved merchant, time, account or category.
    const token=this.navigationToken,screen=this.imageRevision;
    await receiptLiveView.stop();
    if(this.privacyBlocked||!this.captureAppForeground||token!==this.navigationToken||screen!==this.imageRevision||
      this.store!==space||book!==this.ledgerID||this.transitioning)return;
    if(sameBook.some((r:LedgerRecord)=>JSON.stringify(this.store.ledger.find('txn',r.entity_id))!==JSON.stringify(r))){
      this.toast('原账单已变化，请重新核对');return;
    }
    this.postedOrigin=this.page==='已记账单'?'账本':this.page;
    this.postedMatches=sameBook;
    this.postedUncertain=uncertain||sameBook.length!==rows.length;
    this.navigate('已记账单');
  }
  private usePosted(row:LedgerRecord,repeat:boolean):void{
    if(repeat&&this.postedUncertain)return;
    if(this.page!=='已记账单'||this.privacyBlocked||!this.captureAppForeground||this.busy||this.transitioning)return;
    const original=this.store.ledger.find('txn',row.entity_id);
    if(!original||original.deleted||str(original,'ledger_id')!==this.ledgerID||!this.canEditBill(original)||
      JSON.stringify(original)!==JSON.stringify(row)||!this.postedMatches.some((r:LedgerRecord)=>r.entity_id===row.entity_id)){
      this.toast('账单或权限已变化，请重新核对');return;
    }
    if(!['INCOME','EXPENSE'].includes(str(original,'direction'))||str(original,'to_account_id'))return;
    try{
      const selection=repeat?prepareRepeat(this.store.ledger,this.ledgerID,original,util.generateRandomUUID(true)):undefined;
      this.begin(original,false);
      this.editReturn=this.postedOrigin==='记一笔'?'账本':this.postedOrigin;
      if(selection){
        this.repeatSelection=selection;this.pendingID=selection.newID;this.editID='';
        this.externalKey='';this.evidenceKey='';this.tags='';this.excludeBudget=false;
        this.editorAutomatic=true;
      }else this.postedEditVersion=JSON.stringify(original);
      this.postedMatches=[];
      this.navigate('记一笔');
    }catch(e){this.toast((e as Error).message);}
  }
  @Builder postedPage(){
    this.header('已记账单',true)
    if(!this.privacyBlocked){
      this.hint(this.postedUncertain?'发现相似账单，请核对订单和时间。未自动合并或新增，已有待办保留。':this.postedMatches.length>1?'匹配到多笔记录，请逐笔核对。没有自动合并或新增。':'这笔已记过，以下是原账单。')
      ForEach(this.postedMatches,(r:LedgerRecord)=>{
        Column({space:12}){
          Text(str(r,'merchant')||'未填写商户').fontSize(18).fontWeight(FontWeight.Medium).width('100%')
          Text((str(r,'direction')==='INCOME'?'收入':'支出')+' ¥'+moneyText(num(r,'amount_minor')))
            .fontSize(26).fontWeight(FontWeight.Medium).width('100%').fontColor($r('app.color.ink'))
          this.hint(this.recoveryInfo(r))
          if(str(r,'note')){this.hint('备注 · '+str(r,'note'))}
          if(!this.canEditBill(r)){this.hint('其他家庭成员记录，仅记录者可修改。')}
          else if(!str(r,'to_account_id')&&['INCOME','EXPENSE'].includes(str(r,'direction'))){
            Row({space:10}){
              if(!this.postedUncertain&&this.postedMatches.length===1&&!str(r,'refund_of_id')){
                Button('再记一笔').id('posted.repeat').quietButton().layoutWeight(1).onClick(()=>this.usePosted(r,true))
              }
              Button('编辑原单').id('posted.edit').actionButton().layoutWeight(1).onClick(()=>this.usePosted(r,false))
            }.width('100%')
          }
        }.glassPanel().margin({top:14})
      },(r:LedgerRecord)=>r.entity_id+'-'+r.lamport)
      Button('返回').quietButton().width('100%').margin({top:16}).onClick(()=>this.onBackPress())
    }
  }
  begin(row?: LedgerRecord, openEditor:boolean = true): void {
    if(row&&!this.canEditBill(row)){this.toast('这笔家庭账单仅记录者可以修改');return;}
    this.closeVouchers();
    this.continueEntry=false;this.keepEntryAccount=false;this.keepEntryCategory=false;
    this.captureReviewID='';this.captureSnapshot=undefined;this.repeatSelection=undefined;this.postedEditVersion='';
    receiptLiveView.stop().catch(()=>{});
    this.creationCandidate='';
    this.fxJson=row?str(row,'currency_conversion_json'):'';this.fxBase=row?num(row,'amount_minor'):0;
    this.amountPanel='';this.fxRequired=false;this.fxSuggestion='';this.fxSuggestedAmount='';
    this.categoryUserChosen=false;this.editorAutomatic=false;this.editReturn=row&&['分类明细','历史流水','记账日历'].includes(this.page)?this.page:'账本';this.pendingID=util.generateRandomUUID(true);this.excludeBudget=row?.values['exclude_from_budget']===true;this.lastImage='';this.imageDigest='';this.tags=row?str(row,'tags_json').replace(/[\[\]"]/g,''):'';this.editID=row?row.entity_id:'';this.amount=row?moneyText(num(row,'amount_minor')):'';
    this.entryDirection=row?str(row,'direction'):'EXPENSE';this.merchant=row?str(row,'merchant'):'';
    this.note=row?str(row,'note'):'';this.time=dateText(row?num(row,'occurred_at'):Date.now());
    this.accountID=row?str(row,'account_id'):(this.displayLedger.active('account').find((r:LedgerRecord)=>accountAvailable(r,this.ledgerID))?.entity_id||'');
    this.categoryID=row?str(row,'category_id'):'';this.externalKey=row?str(row,'shortcut_external_key'):'';
    this.evidenceKey=row?str(row,'capture_evidence_key'):'';this.reviewReason='';this.categoryCandidates=[];if(openEditor)this.navigate('记一笔');
  }
  columnOptions():SelectOption[]{const out:SelectOption[]=[{value:'未指定'}];return out.concat((this.importParsed?.table.headers||[]).map((h:string,i:number):SelectOption=>({value:(i+1)+' · '+h})));}
  ruleAccountOptions():SelectOption[]{const out:SelectOption[]=[{value:'任意账户'}];return out.concat(this.availableAccounts().map((a:LedgerRecord):SelectOption=>({value:str(a,'name')})));}
  cloudConfig():CloudConfig{return {baseURL:this.cloudURL,model:this.cloudModel,apiKey:this.cloudKey,cloudOnlyScreenshots:this.cloudOnly};}
  async screenshot():Promise<void>{await this.run(async()=>{
    const origin=this.navigationToken,store=this.store,book=this.ledgerID;
    const uri=await this.ocr.chooseImage();
    if(uri&&origin===this.navigationToken&&store===this.store&&book===this.ledgerID)await this.readBillImage(uri,false);
  });}
  // Only a user-selected picture may offer a retry. The ball and automatic queue
  // never reach this dialog, and URI ownership ends with the current review.
  async readBillImage(uri:string,shared:boolean,cloud:boolean=this.cloudOnly):Promise<boolean>{
    const origin=this.navigationToken,store=this.store,book=this.ledgerID,id=++this.imageRevision;
    const current=():boolean=>id===this.imageRevision&&this.captureAppForeground&&origin===this.navigationToken&&
      store===this.store&&book===this.ledgerID&&(!shared||this.incomingImageURI===uri);
    const consume=():void=>{if(shared&&this.incomingImageURI===uri)this.incomingImageURI='';};
    if(!current())return false;
    const digest=await screenshotFingerprint(uri);
    if(!current())return false;
    if(this.lastImage===uri&&this.imageDigest&&digest!==this.imageDigest)throw new Error('图片已变化，请重新选择');
    // A manual fallback has the picture identity but no order number. Replaying
    // this same file must not create a second bill when OCR later reads an ID.
    const picture=store.ledger.pictureRows(digest);
    if(picture.length){
      consume();await this.reviewPosted(picture);return false;
    }
    let result:Receipt|undefined;
    for(let attempt=0;attempt<2&&current();attempt++){
      if(cloud){result=await this.cloud.bill(uri,this.cloudConfig());break;}
      const started=Date.now();
      try{
        result=await this.ocr.readURI(uri,undefined,digest);
        diagnostics.record('local_ocr','ok',Date.now()-started,1);break;
      }catch(e){
        diagnostics.record('local_ocr','failed',Date.now()-started);
        if(!current())return false;
        if(!(e instanceof ReceiptReadFailure))throw e as Error;
        const retry=attempt===0;
        const choice=await this.protectedDialog({
          title:'这张截图还没读清',
          message:(e as Error).message+'。手动补录需要填写金额、时间和账户，不会自动上传图片。',
          buttons:retry?[{text:'取消',color:'#697382'},{text:'手动补录',color:'#2868D8'},{text:'本机重试',color:'#2868D8'}]:
            [{text:'取消',color:'#697382'},{text:'手动补录',color:'#2868D8'}]
        });
        if(!current())return false;
        if(choice.index===2&&retry)continue;
        if(choice.index!==1)return false;
        const empty=attachScreenshotIdentity(parseReceipt(''),digest);
        this.begin(undefined,false);this.lastImage=uri;this.imageDigest=digest;this.externalKey=empty.externalKey;
        this.accountID='';this.time='';
        this.reviewReason='本机未读出账单，请核对收支方向、币种、金额、时间和账户。';
        consume();this.navigate('记一笔');return false;
      }
    }
    if(!result||!current())return false;
    consume();
    const saved=savedCaptureRows(store.ledger,result);
    if(saved.length){await this.reviewPosted(saved,!exactSavedCapture(saved,result,this.ledgerID));return false;}
    return await this.reviewIncomingReceipt(result,uri,digest);
  }
  private async reviewIncomingReceipt(receipt:Receipt,uri:string='',digest:string=''):Promise<boolean>{
    const pending=pendingMatch(quickCapture.pendingItems(this.store.storageNamespace),receipt);
    if(!pending){this.fillReceipt(receipt,uri,digest);return true;}
    // A selected picture can share the same transaction as an existing ball
    // draft. Leave the queue untouched until a successful ledger commit.
    if(!await this.reviewPendingSnapshot(pending,uri,digest))return false;
    if(/^(ALIPAY|WECHAT)(_TXN)?:/.test(receipt.externalKey))this.externalKey=receipt.externalKey;
    this.reviewReason='已找到同笔待核对，沿用原草稿。'+this.reviewReason;
    return true;
  }
  private async reviewPendingSnapshot(item:CaptureItem,uri:string='',digest:string=''):Promise<boolean>{
    const space=this.store,book=this.ledgerID,namespace=space.storageNamespace,screen=this.imageRevision,origin=this.page;
    if(!book||this.privacyBlocked||!this.captureAppForeground||!this.captureReady)return false;
    if(item.ledgerID&&item.ledgerID!==book){
      this.toast('请先切换到来源账本「'+space.ledger.name('ledger',item.ledgerID)+'」核对');return false;
    }
    if(!item.ledgerID){
      const answer=await this.protectedDialog({
        title:'确认待办所属账本',
        message:'旧版待办没有来源账本。是否在当前账本「'+space.ledger.name('ledger',book)+'」核对？取消将保留原待办。',
        buttons:[{text:'取消',color:'#697382'},{text:'在此核对',color:'#2868D8'}]
      });
      if(answer.index!==1)return false;
    }
    if(this.store!==space||this.ledgerID!==book||this.page!==origin||this.imageRevision!==screen||
      this.privacyBlocked||!this.captureAppForeground||!this.captureReady)return false;
    const chosen=quickCapture.selected(namespace,item),rows=savedCaptureRows(space.ledger,chosen.receipt);
    this.notePresented(chosen.id);
    if(rows.length){
      const exact=canClearPosted(chosen,rows,book);
      if(exact)await quickCapture.acknowledgeSelected(namespace,[chosen]);
      if(this.store===space&&book===this.ledgerID&&screen===this.imageRevision&&origin===this.page)await this.reviewPosted(rows,!exact);
      return false;
    }
    this.fillReceipt(chosen.receipt,uri,digest);
    this.captureSnapshot=chosen;this.captureReviewID=chosen.id;this.captureReviewBook=book;this.captureReviewSpace=namespace;
    this.reviewReason='账本「'+space.ledger.name('ledger',book)+'」 · '+this.reviewReason;
    return true;
  }
  private receiptAccount(receipt:Receipt):LedgerRecord|undefined{
    const matches=this.availableAccounts().filter((r:LedgerRecord)=>str(r,'name')===receipt.account);
    return matches.length===1&&(!str(matches[0],'currency')||str(matches[0],'currency')==='CNY')?matches[0]:undefined;
  }
  private receiptDecision(receipt:Receipt,accountID:string):Decision{
    const controls:Control[]=this.learningEnabled?this.savedControls():[{ledger:this.ledgerID,direction:receipt.direction,merchant:merchantKey(receipt.merchant)||'',enabled:false,ignored:[]}];
    return resolve(this.displayLedger,receipt.merchant,receipt.note,receipt.raw,receipt.direction,accountID,this.ledgerID,controls);
  }
  fillReceipt(receipt:Receipt,imageURI:string='',digest:string=''):void {
    this.captureReviewID='';
    this.begin(undefined,false);this.lastImage=imageURI;this.imageDigest=digest;this.editorAutomatic=true;this.amount=receipt.amount;this.entryDirection=receipt.direction;this.merchant=receipt.merchant;this.note=receipt.note;this.time=receipt.occurredAt?dateText(receipt.occurredAt):'';this.externalKey=receipt.externalKey;this.evidenceKey=receipt.evidenceKey||'';
    if(receipt.timeCandidate&&!receipt.occurredAt)this.creationCandidate=dateText(receipt.timeCandidate);
    const fx=receiptCurrency(receipt.raw);
    if(fx&&(fx.conflict||fx.code!=='CNY')){
      this.fxRequired=true;this.amount='';this.fxSuggestion=fx.code;this.fxSuggestedAmount=fx.value;
      if(receipt.occurredAt)this.openFX();
    }
    const hints=receipt.warnings.slice();
    const account=this.receiptAccount(receipt);
    if(receipt.direction==='INCOME'&&!account)this.accountID='';if(account)this.accountID=account.entity_id;else if(receipt.account){this.accountID='';hints.push(receipt.direction==='INCOME'?'到账账户未匹配，请选择实际账户':'付款账户未匹配，请选择实际账户');}else hints.push('未读取到账户，请核对当前选择');
    const decision=this.receiptDecision(receipt,this.accountID);this.categoryID=decision.categoryId||'';this.categoryCandidates=decision.candidates;this.reviewReason=hints.concat([decision.reason]).join('；');this.navigate('记一笔');
  }
  async cloudRetry():Promise<void>{await this.run(async()=>{if(!this.lastImage)throw new Error('请先选择一张截图');await this.readBillImage(this.lastImage,false,true);});}
  learningKey():string{return 'learning-reset-'+importHash(JSON.stringify([this.store.storageNamespace,this.ledgerID]));}
  savedControls():Control[]{
    if(!this.uiPrefs)return [];
    return readLearningControls(this.uiPrefs.getSync(this.learningKey(),'[]') as string,this.ledgerID);
  }
  learningControls():Control[]{return this.learningEnabled?this.savedControls():[{ledger:this.ledgerID,direction:this.entryDirection,merchant:merchantKey(this.merchant)||'',enabled:false,ignored:[]}];}
  classifyEditor():void {const d=resolve(this.displayLedger,this.merchant,this.note,'',this.entryDirection,this.accountID,this.ledgerID,this.learningControls());this.categoryID=d.categoryId||'';this.categoryUserChosen=false;this.editorAutomatic=true;this.categoryCandidates=d.candidates;this.reviewReason=d.reason;}
  @State continueEntry:boolean=false;
  @State keepEntryAccount:boolean=false;
  @State keepEntryCategory:boolean=false;
  canContinueEntry():boolean {
    return !this.repeatSelection&&!this.captureReviewID&&!this.lastImage&&!this.editorAutomatic&&!this.postedEditVersion;
  }
  async save(): Promise<void> {
    if(this.privacyBlocked||this.busy || this.transitioning || !this.loaded)return;
    if(this.amountIssue()){this.toast(this.amountIssue());return;}
    if(this.creationCandidate&&!this.time){this.toast('请核对并确认订单时间或手动填写支付时间');return;}
    const occurred=parseDate(this.time);
    if(!occurred){this.toast('请填写有效日期时间，如 2026-10-14 12:30:00');return;}
    this.busy=true;
    try {
      await receiptLiveView.stop();
      const draft:Draft={id:this.editID||this.pendingID,amount:this.amount,direction:this.entryDirection,merchant:this.merchant,note:this.note,occurredAt:occurred,accountID:this.accountID,categoryID:this.categoryID,ledgerID:this.ledgerID,externalKey:this.externalKey,evidenceKey:this.evidenceKey,currencyConversionJson:this.fxJson,currencyReviewRequired:this.fxRequired};
      const review:ReviewedBill={draft:draft,imageDigest:this.imageDigest,automatic:this.editorAutomatic,categoryUserChosen:this.categoryUserChosen,excludeBudget:this.excludeBudget,tags:this.tags.split(/[,，]/)};
      const pending=this.captureSnapshot,namespace=this.store.storageNamespace;
      if(this.captureReviewID){
        if(!pending||pending.id!==this.captureReviewID||namespace!==this.captureReviewSpace||draft.ledgerID!==this.captureReviewBook||
          !!pending.ledgerID&&pending.ledgerID!==draft.ledgerID)throw new Error('待办或账本已变化，请回到原账本重新核对');
        quickCapture.selected(namespace,pending);
      }
      const repeat=this.repeatSelection,version=this.postedEditVersion;
      if(repeat){
        if(this.privacyBlocked||!this.captureAppForeground||this.page!=='记一笔')return;
        const screen=this.imageRevision,space=this.store;
        const answer=await this.protectedDialog({
          title:'确认再记一笔？',
          message:'原账单已入账。继续会额外新增一笔独立流水，收支和账户统计会再次计算。',
          buttons:[{text:'取消',color:'#697382'},{text:'确认新增',color:'#2868D8'}]
        });
        if(answer.index!==1||this.privacyBlocked||!this.captureAppForeground||screen!==this.imageRevision||
          space!==this.store||this.ledgerID!==repeat.book||this.repeatSelection?.newID!==repeat.newID||
          this.page!=='记一笔'||JSON.stringify(this.currentReviewDraft())!==JSON.stringify(draft))return;
        await space.update((l:Ledger)=>saveConfirmedRepeat(l,review,repeat,true));
      }else{
        await this.store.update((l:Ledger)=>{
          if(version&&JSON.stringify(l.find('txn',draft.id))!==version)throw new Error('原账单已变化，请重新核对');
          saveReviewedBill(l,review);
        });
      }
      if(pending&&pending.id===this.captureReviewID){try{await quickCapture.acknowledgeSelected(namespace,[pending]);this.captureReviewID='';this.captureSnapshot=undefined;this.incomingChanged();}catch{this.toast('账单已保存，待核对入口将在下次打开时核验，不会重复保存');}}
      this.refresh();
      if(this.continueEntry&&this.canContinueEntry()&&this.page==='记一笔'&&this.ledgerID===draft.ledgerID&&
        this.captureAppForeground&&!this.privacyBlocked){
        const account=this.keepEntryAccount,category=this.keepEntryCategory,origin=this.editReturn;
        const next=nextEntry(this.displayLedger,draft,this.ledgerID,account,category);
        this.begin(undefined,false);
        this.editReturn=origin;this.accountID=next.account;this.categoryID=next.category;
        this.entryDirection=next.direction;this.categoryUserChosen=!!next.category;
        this.continueEntry=true;this.keepEntryAccount=account;this.keepEntryCategory=category;
        this.toast('已保存，请填写下一笔金额');
      }else{
        this.navigate(this.editReturn);this.toast(this.editID?'修改已保存':'已记录');
      }
    }catch(e){this.toast((e as Error).message||'保存失败，未更改账本');}
    finally{this.busy=false;}
  }
  async remove(): Promise<void> {
    if(!this.editID || this.busy)return;
    const choice=await this.protectedDialog({title:'删除这笔账单？',message:'删除后可从回收站恢复。再次识别同一笔交易可以重新记录。',buttons:[{text:'取消',color:'#5D6673'},{text:'删除',color:'#C9482F'}]});
    if(choice.index!==1)return;this.busy=true;
    try{await this.store.update((l)=>{
      if(l.transactions().some((r:LedgerRecord)=>str(r,'refund_of_id')===this.editID))throw new Error('原消费有关联退款，请先在搜索流水中解除关联');
      l.edit('txn',this.editID,{},true);
    });this.refresh();this.navigate(this.editReturn);}
    catch(e){this.toast((e as Error).message);}finally{this.busy=false;}
  }
  async addCategory(): Promise<void> {
    if(this.busy||this.transitioning)return;
    const name=this.newCategory,icon=this.categoryNewIcon,parent=this.categoryCreateParent,ledger=this.ledgerID,direction=this.entryDirection;
    const id=util.generateRandomUUID(true),manage=this.page==='分类管理';
    await this.run(async()=>{
      await this.store.update((l:Ledger)=>createCategory(l,id,ledger,direction,parent,name,icon));
      this.newCategory='';this.categoryNewIcon='';this.categoryCreating=false;
      this.refresh();this.toast('分类已创建');
      if(!manage)this.selectCategory(id);else this.categoryParent=parent;
    });
  }
  async addAccount(): Promise<void> {
    const name=this.newAccount.trim();if(!name||name.length>40){this.toast('请填写 1–40 字的账户名称');return;}
    if(this.busy)return;this.busy=true;
    try{await this.store.update((l)=>l.edit('account','harmony-'+util.generateRandomUUID(true),{ledger_id:this.ledgerID,name:name,kind:'CASH',currency:'CNY',balance_minor:0,sort_order:Date.now()}));this.newAccount='';this.refresh();this.toast('账户已创建');}
    catch(e){this.toast((e as Error).message);}finally{this.busy=false;}
  }
  recycleRows():LedgerRecord[] {return recycled(this.displayLedger,this.ledgerID,this.recycleKind,this.recycleQuery);}
  recoveryTitle(row:LedgerRecord):string {
    if(row.entity==='category')return str(row,'name')||'未命名分类';
    const amount=num(row,'amount_minor');
    return (str(row,'merchant')||'未填写商户')+' · '+(Number.isSafeInteger(amount)?'¥'+moneyText(amount):'金额待核对');
  }
  recoveryInfo(row:LedgerRecord):string {
    if(row.entity==='category')return (str(row,'kind')==='INCOME'?'收入':'支出')+' · '+(str(row,'parent_id')?this.displayLedger.name('category',str(row,'parent_id'))||'大分类已停用':'大分类');
    const to=str(row,'to_account_id');
    const title=to?'转账':str(row,'refund_of_id')?'退款':str(row,'direction')==='INCOME'?'收入':'支出';
    return dateText(num(row,'occurred_at'))+'\n'+title+' · '+(this.displayLedger.name('account',str(row,'account_id'))||'账户不可用')+
      (to?' → '+(this.displayLedger.name('account',to)||'账户不可用'):' · '+this.categoryLabel(str(row,'category_id')));
  }
  async confirmRecovery(row:LedgerRecord):Promise<void>{
    await this.run(async()=>{
      const store=this.store,book=this.ledgerID;
      if(row.entity==='txn'&&!this.canEditBill(row))throw new Error('只有原记录者能恢复');
      const expected=JSON.parse(JSON.stringify(row)) as LedgerRecord;
      const others=similarToDeleted(store.ledger,expected),key=similarKey(others);
      // Preflight on a copy, so strong duplicate or missing account failures cannot look actionable.
      restoreChecked(store.ledger.clone(),book,expected,key);
      const details=this.recoveryTitle(row)+'\n'+this.recoveryInfo(row);
      const result=await this.protectedDialog({
        title:others.length?'已有 '+others.length+' 笔相近流水':'恢复到「'+store.ledger.name('ledger',book)+'」？',
        message:details+(others.length?'\n\n已存在\n'+others.slice(0,2).map((t:LedgerRecord)=>this.recoveryTitle(t)+'\n'+this.recoveryInfo(t)).join('\n')+'\n仅在确认为不同交易时恢复。':row.entity==='txn'?'\n恢复后会重新计入账本。':'\n恢复后可在分类中选择。'),
        buttons:[{text:'取消',color:'#697382'},{text:others.length?'不同交易，恢复':'确认恢复',color:'#2868D8'}]
      });
      if(result.index!==1)return;
      if(this.store!==store||book!==this.ledgerID||this.page!=='回收站')throw new Error('账本已变化，请重试');
      await store.update((l:Ledger)=>restoreChecked(l,book,expected,key));
      this.toast('已恢复');
    });
  }
  @Builder recyclePage(){
    this.header('回收站',true)
    Column({space:14}){
      Row({space:10}){
        Button('已删账单').ballChoiceStyle(this.recycleKind==='txn').layoutWeight(1).onClick(()=>{this.recycleKind='txn';this.recycleQuery='';this.recycleLimit=25;})
        Button('停用分类').ballChoiceStyle(this.recycleKind==='category').layoutWeight(1).onClick(()=>{this.recycleKind='category';this.recycleQuery='';this.recycleLimit=25;})
      }.width('100%')
      TextInput({text:this.recycleQuery,placeholder:this.recycleKind==='txn'?'搜索商户或备注':'搜索分类名称'}).id('recycle-query')
        .height(46).borderRadius(16).backgroundColor($r('app.color.field')).fontColor($r('app.color.ink')).cancelButton({style:CancelButtonStyle.INPUT}).onChange((v:string)=>{this.recycleQuery=v;this.recycleLimit=25;})
      this.hint(this.displayLedger.name('ledger',this.ledgerID)+' · '+this.recycleRows().length+' 项'+(this.activeFamilyID?' · 仅可恢复本人记录的账单':''))
    }.glassPanel()
    if(this.recycleRows().length===0){this.section(this.recycleQuery?'没有匹配的记录':this.recycleKind==='txn'?'当前账本没有已删账单':'当前账本没有停用分类')}
    else{
      Column(){ForEach(this.recycleRows().slice(0,this.recycleLimit),(r:LedgerRecord)=>{
        Row({space:8}){
          Column({space:5}){
            Text(this.recoveryTitle(r)).fontColor($r('app.color.ink')).fontSize(16).fontWeight(FontWeight.Medium).width('100%').maxLines(2).textOverflow({overflow:TextOverflow.Ellipsis})
            Text(this.recoveryInfo(r)).fontColor($r('app.color.soft')).fontSize(13).width('100%')
            if(str(r,'note')){Text(str(r,'note')).fontColor($r('app.color.faint')).width('100%').fontSize(12).maxLines(2).textOverflow({overflow:TextOverflow.Ellipsis})}
          }.layoutWeight(1)
          if(r.entity!=='txn'||this.canEditBill(r)){Button('恢复').quietButton().height(40).id('restore-'+r.entity_id).onClick(()=>this.confirmRecovery(r))}
          else{Text('仅查看').fontSize(13).fontColor($r('app.color.faint'))}
        }.width('100%').padding({top:14,bottom:14})
        Divider().color($r('app.color.divider'))
      },(r:LedgerRecord)=>r.entity+':'+r.entity_id+':'+this.displayLedger.state.clock)
      if(this.recycleRows().length>this.recycleLimit){Button('显示更多').quietButton().margin({top:14}).onClick(()=>this.recycleLimit+=25)}
      }.glassPanel().margin({top:14})
    }
  }
  async importNASCertificate():Promise<void>{await this.run(async()=>{const files=await new picker.DocumentViewPicker(this.context()).select({maxSelectNumber:1,fileSuffixFilters:['NAS 公开 CA|.pem,.crt']});if(!files.length)return;const pem=decodeBillText(await readBillBytes(files[0]));const choice=await this.protectedDialog({title:'信任这台 NAS 的 CA？',message:'仅为 '+this.nasURL.split('/family/space/')[0]+' 添加此证书。请使用自己 NAS 导出的公开 CA；系统仍会校验域名和证书链。',buttons:[{text:'取消',color:'#697382'},{text:'导入证书',color:'#2868D8'}]});if(choice.index!==1)return;const hash=await this.nas.trust.save(this.nasURL,pem);this.syncInfo='CA 已保存，证书摘要 '+hash.slice(0,16)+'…；可重新同步';});}
  syncStatusKey():string{return 'nas-last-'+importHash(this.dataNamespace()+'|'+(this.store.connection?.deviceID||''));}
  async loadSyncStatus():Promise<void>{
    this.pairedAddress=this.store.connection?.baseURL||'';
    this.snapshotsLoaded=false;this.snapshotItems=[];
    this.syncInfo=this.store.connection?'已配对，可立即同步':'NAS 为可选项，离线记账不受影响';
    if(!this.store.connection)return;
    const key=this.syncStatusKey();
    try{
      const at=await this.uiPrefs?.get(key,0) as number;
      if(this.syncStatusKey()===key&&Number.isSafeInteger(at)&&at>0&&at<=Date.now())this.syncInfo='上次成功同步 · '+dateText(at);
    }catch{}
  }
  async synchronize(pair:boolean):Promise<void>{
    if(this.busy||this.transitioning||!this.loaded)return;this.busy=true;const started=Date.now();
    try{
      if(pair&&(this.activeFamilyID||this.familyProfile))throw new Error('家庭身份已绑定，请直接同步；不会用其他配对码替换当前空间');
      if(!pair&&this.store.connection&&this.store.connection.baseURL!==this.nasURL.trim())throw new Error('地址与已配对的 NAS 不同，请先恢复原地址再同步');
      const connection=pair?await this.nas.pair(this.nasURL,this.pairCode):this.store.connection;
      if(!connection)throw new Error('请先填写 NAS 地址并配对');
      const counts:SyncCounts={pushed:0,pulled:0,retried:false};
      const baseline=this.store.ledger.clone();const result=pair?await this.nas.bind(baseline,connection):await this.nas.synchronize(baseline,connection,counts);
      await this.store.update((l)=>{l.acceptSync(result,baseline);},connection);
      this.pairCode='';this.pairedAddress=connection.baseURL;this.nasURL=connection.baseURL;if(pair){this.snapshotsLoaded=false;this.snapshotItems=[];}this.refresh();
      const at=Date.now();
      this.syncInfo=pair?'配对成功，请点击同步上传本机账单':(counts.retried?'重试成功':'同步完成')+' · '+dateText(at)+'\n上传 '+counts.pushed+' 项改动，接收 '+counts.pulled+' 项改动';
      if(!pair){
        try{await this.uiPrefs?.put(this.syncStatusKey(),at);await this.uiPrefs?.flush();}catch{}
      }
      diagnostics.record('nas_sync','ok',Date.now()-started,counts.pushed+counts.pulled);
      this.toast(pair?'配对成功':'同步完成');
    }catch(e){
      diagnostics.record('nas_sync','failed',Date.now()-started);
      this.syncInfo=(e as Error).message||'同步失败，本机账本已保留';this.toast(this.syncInfo);
    }
    finally{this.busy=false;}
  }
  @Builder uiGlyph(name:string,size:number,color:ResourceColor) {
    Shape(){
      Path().commands(uiIcons[name]||uiIcons['list']).fill(Color.Transparent).stroke(color).strokeWidth('1.95px')
        .strokeLineCap(LineCapStyle.Round).strokeLineJoin(LineJoinStyle.Round)
    }.viewPort({x:0,y:0,width:'24px',height:'24px'}).width(size).height(size).hitTestBehavior(HitTestMode.None)
  }
  @Builder header(title: string, back: boolean = false) {
    Row({space:12}) {
      if(back){
        Button({type:ButtonType.Circle}){
          SymbolGlyph($r('sys.symbol.arrow_left')).fontSize(22).fontColor([$r('app.color.ink')])
        }.width(44).height(44).backgroundColor($r('app.color.surface')).id('page-back')
          .accessibilityText('返回').onClick(()=>this.onBackPress())
      }
      Column({space:4}) {
        Text(title).fontSize(back?21:26).fontWeight(FontWeight.Bold).fontColor($r('app.color.ink')).maxLines(1)
          .minFontSize(16).maxFontSize(back?21:26).textOverflow({overflow:TextOverflow.Ellipsis})
        if(!back){Text((this.activeFamilyID?'家庭 · ':'')+(this.displayLedger.name('ledger',this.ledgerID)||'日常')).fontSize(13).fontColor($r('app.color.soft')).maxLines(1).textOverflow({overflow:TextOverflow.Ellipsis})}
      }.alignItems(HorizontalAlign.Start).layoutWeight(1)
      if(this.busy){LoadingProgress().width(24).height(24)}
    }.width('100%').height(back?68:76)
  }
  @Builder section(title:string,caption:string='') {
    Column({space:5}){Text(title).fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'));if(caption){Text(caption).fontSize(12).fontColor($r('app.color.faint'))}}.alignItems(HorizontalAlign.Start).width('100%').padding({top:16,bottom:12})
  }
  @Builder settingGroup(title:string) {
    Text(title).fontSize(14).fontWeight(FontWeight.Medium).fontColor($r('app.color.soft')).width('100%')
      .padding({left:14,top:20,bottom:8})
  }
  @Builder settingIcon(symbol:string) {
    Column(){this.uiGlyph(symbol,18,Color.White)}.width(30).height(30).borderRadius(15)
      .justifyContent(FlexAlign.Center)
      .backgroundColor(['lock','wallet','growth','filter'].includes(symbol)?'#128669':
        ['people','chart','pro','spark'].includes(symbol)?'#7460CD':
        ['clock','coins','calendar'].includes(symbol)?'#CB651A':
        ['trash','swap'].includes(symbol)?'#657080':'#1472D8')
  }
  @Builder settingsRow(title:string,subtitle:string,symbol:string,action:()=>void) {
    Row({space:12}){
      if(this.page==='设置'){this.settingIcon(symbol)}else{this.uiGlyph(symbol,21,$r('app.color.soft'))}
      if(this.page==='设置'){
        Text(title).fontSize(16).fontColor($r('app.color.ink')).layoutWeight(1)
        if(subtitle){Text(subtitle).fontSize(13).fontColor($r('app.color.soft')).maxLines(1).constraintSize({maxWidth:'46%'}).textOverflow({overflow:TextOverflow.Ellipsis})}
      }else{
        Column({space:5}){
          Text(title).fontSize(16).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
          if(subtitle){Text(subtitle).fontSize(12).fontColor($r('app.color.soft')).maxLines(2)}
        }.alignItems(HorizontalAlign.Start).layoutWeight(1)
      }
      Column(){this.uiGlyph('chevron',15,$r('app.color.faint'))}.opacity(0.64)
    }.width('100%').constraintSize({minHeight:this.page==='设置'?54:56}).padding({top:9,bottom:9})
      .borderRadius(12).stateStyles({pressed:{.backgroundColor($r('app.color.field'))},normal:{.backgroundColor(Color.Transparent)}})
      .onClick(action)
  }
  @Builder hint(text:string) {Text(text).fontSize(13).fontColor($r('app.color.soft')).lineHeight(21).width('100%').margin({top:12,bottom:12})}
  private categoryImageID(id:string):string{
    const c=this.displayLedger.find('category',id);
    return c&&!c.deleted&&str(c,'ledger_id')===this.ledgerID?str(c,'icon')||'tag':'tag';
  }
  private rowCaption(row:LedgerRecord):string{
    const account=this.displayLedger.name('account',str(row,'account_id'));
    const to=str(row,'to_account_id');
    const name=this.categoryLabel(str(row,'category_id')).split('/');
    const title=to?(account||'转出')+' → '+(this.displayLedger.name('account',to)||'转入'):
      (this.displayLedger.isRefund(row)?'退款':name[name.length-1])+(account?' · '+account:'');
    return title+(this.activeFamilyID?(this.canEditBill(row)?' · 我记录的':' · 其他成员记录'):'');
  }
  @Builder billRow(row: LedgerRecord) {
    Row({space:11}) {
      if(str(row,'to_account_id')){
        Column(){this.uiGlyph('swap',22,$r('app.color.brand'))}.justifyContent(FlexAlign.Center).width(34).height(34).borderRadius(10).backgroundColor($r('app.color.brand_soft'))
      }else{this.categoryArt(this.categoryLabel(str(row,'category_id')),34,this.categoryImageID(str(row,'category_id')))}
      Column({space:4}) {
        Text(str(row,'merchant')||(str(row,'to_account_id')?'账户转账':this.categoryLabel(str(row,'category_id')))).fontSize(16).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).maxLines(1).textOverflow({overflow:TextOverflow.Ellipsis})
        Text(this.rowCaption(row)).fontSize(12).fontColor($r('app.color.soft')).maxLines(1).textOverflow({overflow:TextOverflow.Ellipsis})
        if(str(row,'currency_conversion_json')){Text(conversionLabel(str(row,'currency_conversion_json'),num(row,'amount_minor'))).fontSize(12).fontColor($r('app.color.soft')).maxLines(2)}
      }.layoutWeight(1).alignItems(HorizontalAlign.Start)
      Column({space:3}){
        Text((str(row,'to_account_id')?'↔ ':str(row,'direction')==='INCOME'?'+':'−')+moneyText(num(row,'amount_minor')))
          .fontSize(17).maxFontSize(17).minFontSize(12).maxLines(1).fontWeight(FontWeight.Medium)
          .fontColor(str(row,'to_account_id')?$r('app.color.soft'):str(row,'direction')==='INCOME'?$r('app.color.income'):$r('app.color.expense'))
        Text(dateText(num(row,'occurred_at')).slice(['账本','历史流水'].includes(this.page)?11:5,16)).fontSize(12).fontColor($r('app.color.soft'))
      }.constraintSize({maxWidth:'47%'}).alignItems(HorizontalAlign.End)
    }.width('100%').constraintSize({minHeight:66}).padding({top:10,bottom:10}).onClick(()=>{if(!this.canEditBill(row)){this.protectedDialog({title:'家庭账单详情',message:'商户：'+(str(row,'merchant')||'未填写')+'\n金额：¥'+moneyText(num(row,'amount_minor'))+'\n分类：'+this.categoryLabel(str(row,'category_id'))+'\n账户：'+this.displayLedger.name('account',str(row,'account_id'))+'\n时间：'+dateText(num(row,'occurred_at'))+'\n备注：'+(str(row,'note')||'无')+'\n仅记录者可以修改或删除。',buttons:[{text:'知道了',color:'#2868D8'}]});}else if(!str(row,'to_account_id')&&['EXPENSE','INCOME'].includes(str(row,'direction')))this.begin(row);else this.beginTransfer(row);})
  }
  @Builder billList(items: LedgerRecord[]) {
    Column() {
      if(!items.length){Text('没有账单').fontColor($r('app.color.faint')).padding(32)}
      ForEach(items.slice(0,this.billLimit),(row:LedgerRecord)=>{this.billRow(row);Divider().color($r('app.color.divider'));},(row:LedgerRecord)=>row.entity_id+'-'+this.displayLedger.state.clock)
      if(items.length>this.billLimit){Button('再加载 '+Math.min(100,items.length-this.billLimit)+' 笔 · 共 '+items.length+' 笔').quietButton().width('100%').margin({top:8}).onClick(()=>this.billLimit+=100)}
    }.glassPanel()
  }
  resetReview():void{
    this.historyAccount='';this.historyCategory='';this.historyTag='';
    this.showDates=false;this.historyMode='全部';this.historyFrom='';this.historyTo='';this.search='';this.historyLimit=50;
    this.refundTarget='';this.refundID='';this.originalQuery='';this.reviewCache=undefined;this.reviewLedger=undefined;
  }
  @State historyAccount:string='';
  @State historyCategory:string='';
  @State historyTag:string='';
  historyResult():ReviewResult{
    const key=JSON.stringify([this.ledgerID,this.displayLedger.state.clock,this.displayLedger.familyMemberID,this.search,this.historyMode,this.historyFrom,this.historyTo,this.historyAccount,this.historyCategory,this.historyTag]);
    if(this.reviewLedger===this.displayLedger&&this.reviewKey===key&&this.reviewCache)return this.reviewCache;
    const result=billReview(this.displayLedger,{book:this.ledgerID,query:this.search,mode:this.historyMode,from:this.historyFrom,to:this.historyTo,
      accountID:this.historyAccount,categoryID:this.historyCategory,tag:this.historyTag});
    this.reviewLedger=this.displayLedger;this.reviewKey=key;this.reviewCache=result;return result;
  }
  reviewLabel(r?:LedgerRecord):string{
    if(!r)return '记录已变化';
    return (str(r,'merchant')||'未填写商户')+' · ¥'+moneyText(num(r,'amount_minor'))+' · '+dateText(num(r,'occurred_at'))+' · '+(this.displayLedger.name('account',str(r,'account_id'))||'历史账户')+' · 尾号 '+r.entity_id.slice(-8);
  }
  startRefund(row:LedgerRecord):void{
    this.refundTarget=row.entity_id;this.refundID=util.generateRandomUUID(true);this.refundAccount=str(row,'account_id');this.originalQuery='';this.refundLimit=30;
    this.refundValue=moneyText(refundable(this.displayLedger,row));this.refundTime=dateText(Date.now());this.navigate('核对退款');
  }
  async confirmRefund(origin:string,create:boolean):Promise<void>{
    if(this.busy||this.transitioning)return;
    const id=this.refundTarget,book=this.ledgerID,store=this.store,createdID=this.refundID;
    const prompt=create?'新增 ¥'+this.refundValue+' 退款？':origin?'将这笔收入关联到原消费？':'改回普通收入？';
    const description=create?'已记过收入时，请取消并在那笔收入下关联原消费，避免多记一笔。':origin?this.reviewLabel(this.displayLedger.find('txn',origin))+'。关联后冲减支出，不新增流水。':'保留原流水和到账账户，恢复为普通收入。';
    const result=await this.protectedDialog({title:prompt,message:description,buttons:[{text:'取消',color:'#697382'},{text:'确认',color:'#2868D8'}]});
    if(result.index!==1||this.page!=='核对退款'||id!==this.refundTarget||store!==this.store||book!==this.ledgerID)return;
    await this.run(async()=>{
      await store.update((l:Ledger)=>{
        if(create)newRefund(l,book,id,createdID,this.refundValue,this.refundAccount,parseDate(this.refundTime));
        else linkRefund(l,book,id,origin);
      });
      this.navigate('历史流水',true);this.toast(create?'已登记退款':origin?'已关联原消费':'已解除关联');
    });
  }
  filterChanged():void{
    this.historyLimit=50;
    if(this.page==='批量整理'){this.bulkIDs=[];this.bulkCategoryID='';this.bulkDestination='';}
  }
  private historyFacetValues(kind:string,labels:boolean):string[]{
    const review=this.historyResult();
    if(kind==='tag')return labels?review.tags.map((tag:string):string=>tag?'#'+tag:'全部标签'):review.tags;
    const values:string[]=[];
    const choices=kind==='account'?review.accounts:review.categories;
    for(const choice of choices)values.push(labels?choice.label:choice.id);
    return values;
  }
  private historyFacetIndex(kind:string):number{
    const selected=kind==='account'?this.historyAccount:kind==='category'?this.historyCategory:this.historyTag;
    return this.historyFacetValues(kind,false).indexOf(selected);
  }
  private historyFilterCount():number{
    return (this.historyAccount?1:0)+(this.historyCategory?1:0)+(this.historyTag?1:0)+(this.historyFrom||this.historyTo?1:0);
  }
  private historySummary():string{
    const labels:string[]=[];
    if(this.historyMode!=='全部')labels.push(this.historyMode);
    if(this.historyAccount)labels.push(this.historyFacetValues('account',true)[this.historyFacetIndex('account')]||'历史账户');
    if(this.historyCategory)labels.push(this.historyFacetValues('category',true)[this.historyFacetIndex('category')]||'历史分类');
    if(this.historyTag)labels.push('#'+this.historyTag);
    if(this.historyFrom||this.historyTo)labels.push(this.historyFrom&&this.historyTo?this.historyFrom+' 至 '+this.historyTo:this.historyFrom?this.historyFrom+' 起':this.historyTo+' 及以前');
    return labels.join(' · ');
  }
  private clearHistoryFilters():void{
    const query=this.search;
    this.resetReview();
    this.search=query;
    this.filterChanged();
  }
  private async compareHistoryGroup(id:string):Promise<void>{
    const group=this.historyResult().groups.get(id);
    if(!group){this.toast('流水已变化，请重新核对');return;}
    const book=this.ledgerID,store=this.store;
    const peers=group.members.slice();
    let selected=0;
    while(selected<peers.length&&peers[selected].row.entity_id!==id)selected++;
    if(selected===peers.length)return;
    const current=peers.splice(selected,1);
    let offset=0;
    while(this.page==='历史流水'&&this.ledgerID===book&&this.store===store&&this.historyResult().groups.get(id)===group){
      const lines:string[]=[];
      for(const item of current.concat(peers.slice(offset,offset+2))){
        const row=item.row,note=str(row,'note').trim();
        lines.push((row.entity_id===id?'本笔 · ':'')+this.reviewLabel(row)+'\n'+item.origin+' · '+
          this.categoryLabel(str(row,'category_id'))+(note?'\n'+note.slice(0,50):''));
      }
      const next=offset+2<peers.length;
      try{
        const reply=await this.protectedDialog({
          title:'同组 '+group.members.length+' 笔 · 仅供核对',
          message:group.reason+'，本组对照不受筛选限制。\n\n'+lines.join('\n\n'),
          buttons:offset>0?(next?[{text:'关闭',color:'#697382'},{text:'上一页',color:'#2868D8'},{text:'下一页',color:'#2868D8'}]:
            [{text:'关闭',color:'#697382'},{text:'上一页',color:'#2868D8'}]):
            (next?[{text:'关闭',color:'#697382'},{text:'下一页',color:'#2868D8'}]:[{text:'关闭',color:'#2868D8'}])
        });
        if(reply.index<=0)return;
        if(offset>0&&reply.index===1)offset-=2;
        else if(next)offset+=2;
        else return;
      }catch{return;}
    }
  }
  @Builder historyFacet(kind:string){
    Select(this.selectItems(this.historyFacetValues(kind,true))).id('history-'+kind).optionField().height(42).width('100%')
      .selected(this.historyFacetIndex(kind)).value(this.historyFacetValues(kind,true)[this.historyFacetIndex(kind)]||'选项已变化，请重新选择')
      .enabled(this.historyFacetValues(kind,false).length>1||this.historyFacetIndex(kind)<0)
      .onSelect((index:number)=>{
        const selected=this.historyFacetValues(kind,false)[index];
        if(selected===undefined)return;
        if(kind==='account')this.historyAccount=selected;
        else if(kind==='category')this.historyCategory=selected;
        else this.historyTag=selected;
        this.filterChanged();
      })
  }
  @Builder billFilters(){
    Column({space:12}){
      Search({value:this.search,placeholder:'商户、备注、分类、账户或标签'}).id('history-query')
        .width('100%').height(46).borderRadius(16).backgroundColor($r('app.color.field'))
        .onChange((v:string)=>{this.search=v;this.filterChanged();})
      Row({space:7}){
        Select(this.selectItems(REVIEW_MODES)).id('history-mode').optionField().selected(REVIEW_MODES.indexOf(this.historyMode)).value(this.historyMode).height(40).font({size:14})
          .onSelect((n:number)=>{this.historyMode=REVIEW_MODES[n];this.filterChanged();})
        Button((this.showDates?'收起':'筛选')+(this.historyFilterCount()?' · '+this.historyFilterCount():'')).id('history-expand').quietButton().height(40).fontSize(14)
          .padding({left:12,right:12}).onClick(()=>this.showDates=!this.showDates)
        Blank()
        Text(this.historyResult().rows.length+' 笔').fontSize(13).fontColor($r('app.color.soft'))
        Button('重置').id('history-reset').quietButton().height(40).backgroundColor(Color.Transparent).padding({left:7,right:7}).onClick(()=>{this.resetReview();this.filterChanged();})
      }.width('100%')
      if(this.showDates){
        this.historyFacet('account')
        this.historyFacet('category')
        if(this.historyResult().tags.length>1||this.historyTag){this.historyFacet('tag')}
        Row({space:8}){
          TextInput({text:this.historyFrom,placeholder:'起始 YYYY-MM-DD'}).id('history-from').layoutWeight(1).height(44).fontSize(14).backgroundColor($r('app.color.field')).onChange((v:string)=>{this.historyFrom=v;this.filterChanged();})
          TextInput({text:this.historyTo,placeholder:'结束 YYYY-MM-DD'}).id('history-to').layoutWeight(1).height(44).fontSize(14).backgroundColor($r('app.color.field')).onChange((v:string)=>{this.historyTo=v;this.filterChanged();})
        }
      }
      if(!this.showDates&&(this.historyFilterCount()||this.historyMode!=='全部')){
        Row({space:8}){
          Text(this.historySummary()).layoutWeight(1).fontSize(13).fontColor($r('app.color.soft')).maxLines(2).textOverflow({overflow:TextOverflow.Ellipsis})
          Button('清除筛选').id('history-clear-filters').quietButton().height(36).fontSize(13).padding({left:9,right:9})
            .onClick(()=>this.clearHistoryFilters())
        }.width('100%')
      }
      if(this.historyResult().error){Text(this.historyResult().error).width('100%').fontColor($r('app.color.expense')).fontSize(13)}
      else if(this.historyMode==='疑似重复'){this.hint('按交易标识或同账户、同秒、同额、同商户查找。仅供核对，不自动合并或删除。')}
      else if(this.page==='批量整理'){this.hint('更改筛选条件将清空已选流水。')}
      else if(this.historyMode==='退款'){this.hint('已记为收入的退款可直接关联原消费。')}
    }.glassPanel().padding(14).margin({bottom:14})
  }
  @Builder historyPage(){
    this.header('搜索流水',true)
    this.billFilters()
    if(this.historyResult().rows.length&&!this.historyResult().error&&(this.historyFilterCount()>0||this.search||this.historyMode!=='全部')){
      Row({space:8}){
        Text(this.filteredTotalsLabel()).fontSize(13).fontColor($r('app.color.soft')).layoutWeight(1).lineHeight(19)
        Button('导出结果').id('export-filtered').quietButton().height(38).fontSize(14).onClick(()=>this.exportBills(true))
      }.width('100%').padding({left:8,right:6,bottom:12})
    }
    Column({space:6}){
      if(!this.historyResult().rows.length){
        Column({space:10}){
          SymbolGlyph($r('sys.symbol.magnifyingglass')).fontSize(30).fontColor([$r('app.color.brand')])
          Text('没有符合条件的流水').fontSize(16).fontColor($r('app.color.ink')).fontWeight(FontWeight.Medium)
        }.width('100%').padding({top:24,bottom:20})
        if(this.search||this.historyFilterCount()||this.historyMode!=='全部'){
          Button('重置搜索和筛选').id('history-empty-reset').quietButton().height(40).onClick(()=>{this.resetReview();this.filterChanged();})
        }
      }
      ForEach(this.historyResult().rows.slice(0,this.historyLimit),(r:LedgerRecord)=>{
        Column({space:4}){
          this.billRow(r)
          if(str(r,'note')){Text(str(r,'note')).fontSize(13).fontColor($r('app.color.soft')).maxLines(2).width('100%')}
          if(this.historyResult().rowTags.has(r.entity_id)){
            Text('#'+this.historyResult().rowTags.get(r.entity_id)!.join('  #')).fontSize(13).fontColor($r('app.color.brand')).maxLines(2).textOverflow({overflow:TextOverflow.Ellipsis})
          }
          Row(){
            Text(dateText(num(r,'occurred_at'))).fontSize(12).fontColor($r('app.color.soft')).layoutWeight(1)
            if(this.historyMode==='疑似重复'){
              Button('核对本组 · '+(this.historyResult().groups.get(r.entity_id)?.members.length||0)+' 笔')
                .id('history-compare-'+r.entity_id).quietButton().height(36).fontSize(13).padding({left:11,right:11}).onClick(()=>this.compareHistoryGroup(r.entity_id))
            }else if(this.canEditBill(r)&&!str(r,'to_account_id')&&['INCOME','EXPENSE'].includes(str(r,'direction'))){
              Button(str(r,'direction')==='INCOME'?(str(r,'refund_of_id')?'查看退款关联':'关联原消费'):'登记退款')
                .quietButton().height(36).fontSize(13).padding({left:11,right:11}).onClick(()=>this.startRefund(r))
            }
          }.width('100%')
          Divider().color($r('app.color.divider')).margin({top:8})
        }.alignItems(HorizontalAlign.Start).width('100%')
      },(r:LedgerRecord)=>r.entity_id+'-'+this.historyMode+'-'+this.displayLedger.state.clock)
      if(this.historyResult().rows.length>this.historyLimit){Button('加载更多').quietButton().onClick(()=>this.historyLimit+=50)}
    }.glassPanel()
  }
  reviewTarget():LedgerRecord{return this.displayLedger.find('txn',this.refundTarget)!;}
  refundChoices():LedgerRecord[]{return refundCandidates(this.displayLedger,this.ledgerID,this.refundTarget,this.originalQuery);}
  @Builder refundPage(){
    this.header('核对退款',true)
    if(this.displayLedger.find('txn',this.refundTarget)){
      Column({space:14}){
        this.hint(this.reviewLabel(this.reviewTarget()))
        if(str(this.reviewTarget(),'direction')==='EXPENSE'){
          Text('剩余可退 ¥'+moneyText(refundable(this.displayLedger,this.reviewTarget()))).fontSize(20)
          this.input({label:'到账金额（元）',value:this.refundValue,change:(v:string)=>this.refundValue=v})
          this.input({label:'退款时间',value:this.refundTime,change:(v:string)=>this.refundTime=v})
          this.accountPicker('退款到账账户',this.refundAccount,(v:string)=>this.refundAccount=v)
          Button('新增退款').actionButton().width('100%').enabled(!this.busy&&refundable(this.displayLedger,this.reviewTarget())>0).onClick(()=>this.confirmRefund('',true))
        }else if(str(this.reviewTarget(),'refund_of_id')){
          this.hint('原消费 · '+this.reviewLabel(this.displayLedger.find('txn',str(this.reviewTarget(),'refund_of_id'))))
          Button('解除关联').quietButton().onClick(()=>this.confirmRefund('',false))
        }else{
          this.input({label:'查找原消费',value:this.originalQuery,change:(v:string)=>{this.originalQuery=v;this.refundLimit=30;}})
          if(!this.refundChoices().length){this.hint('没有可关联的消费，请核对金额和日期')}
          ForEach(this.refundChoices().slice(0,this.refundLimit),(r:LedgerRecord)=>{
            this.settingsRow(str(r,'merchant')||'原消费',this.reviewLabel(r),'swap',()=>this.confirmRefund(r.entity_id,false))
          },(r:LedgerRecord)=>r.entity_id)
          if(this.refundChoices().length>this.refundLimit){Button('显示更多').quietButton().onClick(()=>this.refundLimit+=30)}
        }
      }.glassPanel()
    }
  }

  private summaryLedger?:Ledger;
  private overviewKey:string='';
  private overviewData?:BookOverview;
  private summaryBudget?:Budget;
  @State compactBook:boolean=false;
  @State calendarOpen:boolean=false;
  @State calendarYear:number=new Date().getFullYear();
  private overview():BookOverview{
    const key=JSON.stringify([this.ledgerID,this.month,this.period,this.billLimit,this.displayLedger.state.clock,this.overviewDay,dateText(Date.now()).slice(0,10)]);
    if(!this.overviewData||this.overviewKey!==key||this.summaryLedger!==this.displayLedger){
      this.overviewData=bookOverview(this.displayLedger,this.filtered(),this.billLimit,Date.now());
      this.overviewKey=key;
      this.summaryLedger=this.displayLedger;
      this.summaryBudget=undefined;
      if(this.period==='月'){
        try{this.summaryBudget=budgets(this.displayLedger,this.ledgerID,this.month).find((b:Budget)=>!b.categoryId);}
        catch(_){/* Invalid budget data must not hide the ledger. */}
      }
    }
    return this.overviewData;
  }
  private overviewBudget():string {
    this.overview();
    const b=this.summaryBudget;
    if(!b)return '';
    try{
      const left=b.amountMinor-this.spent(b);
      return (left<0?'预算超出':'预算剩余')+' ¥ '+moneyText(Math.abs(left));
    }catch(_){return '核对预算';}
  }
  private viewMonth(month:string,period:string):void{
    this.month=month;this.period=period;this.calendarOpen=false;this.billLimit=100;
  }
  private stepBook(step:number):void{
    try{this.viewMonth(shiftOverviewMonth(this.month,this.period,step),this.period);}
    catch(_){this.toast('已到可查看的日期范围');}
  }
  private showCalendar():void{
    this.calendarYear=Number(this.month.slice(0,4));
    this.getUIContext().animateTo({duration:this.reduceMotion?0:210,curve:Curve.EaseOut},()=>this.calendarOpen=!this.calendarOpen);
  }
  private startReview(bulk:boolean):void{
    this.resetReview();
    if(bulk){
      this.bulkIDs=[];this.bulkDestination='';this.bulkCategoryID='';this.showDates=true;
      this.historyFrom=this.month.slice(0,4)+(this.period==='年'?'-01':this.month.slice(4))+'-01';
      this.historyTo=this.period==='年'?this.month.slice(0,4)+'-12-31':this.month+'-'+new Date(Number(this.month.slice(0,4)),Number(this.month.slice(5)),0).getDate();
    }
    this.navigate(bulk?'批量整理':'历史流水');
  }
  @Builder periodArrow(previous:boolean){
    SymbolGlyph(previous?$r('sys.symbol.chevron_left'):$r('sys.symbol.chevron_right'))
      .fontSize(18).fontWeight(FontWeight.Medium).fontColor([$r('app.color.ink')])
  }
  @Builder bookIcon(icon:string,title:string,key:string,action:()=>void){
    Button({type:ButtonType.Circle}){
      if(icon==='back'||icon==='chevron'){this.periodArrow(icon==='back')}
      else{
        SymbolGlyph(icon==='search'?$r('sys.symbol.magnifyingglass'):icon==='scan'?$r('sys.symbol.line_viewfinder'):
          this.compactBook?$r('sys.symbol.rectangle_grid_2x1'):$r('sys.symbol.list_bullet'))
          .fontSize(21).fontColor([$r('app.color.ink')])
      }
    }
      .width(42).height(42).backgroundColor(Color.Transparent).accessibilityText(title).id(key).onClick(action)
  }
  @Builder bookHeader(){
    Row({space:2}){
      Row({space:4}){
        Text((this.activeFamilyID?'家庭 · ':'')+(this.displayLedger.name('ledger',this.ledgerID)||'我的账本')).id(this.activeFamilyID?'shared-title':'personal-title')
          .fontSize(26).minFontSize(18).maxFontSize(26).fontWeight(FontWeight.Bold).fontColor($r('app.color.ink'))
          .maxLines(1).textOverflow({overflow:TextOverflow.Ellipsis}).flexShrink(1)
        this.uiGlyph('chevron',16,$r('app.color.soft'))
      }.layoutWeight(1).height(50).id('book-switch').accessibilityText('切换账本').onClick(()=>this.navigate('账本管理'))
      if(this.busy){LoadingProgress().width(22).height(22)}
      else{
        this.bookIcon(this.compactBook?'panel':'list',this.compactBook?'展开收支':'精简收支','book-density',()=>this.compactBook=!this.compactBook)
        this.bookIcon('search','搜索流水与筛选','review-history',()=>this.startReview(false))
        this.bookIcon('scan','快捷识别与相册','book-scan',()=>this.navigate('快捷记账'))
      }
    }.width('100%').height(70)
  }
  @Builder monthGrid(){
    Column({space:6}){
      Row(){
        this.bookIcon('back','上一年','year-prev',()=>this.calendarYear=Math.max(1901,this.calendarYear-1))
        Text(this.calendarYear+' 年').fontSize(16).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).textAlign(TextAlign.Center).layoutWeight(1)
        this.bookIcon('chevron','下一年','year-next',()=>this.calendarYear=Math.min(2099,this.calendarYear+1))
      }.width('100%')
      GridRow({columns:4,gutter:{x:6,y:6}}){
        ForEach([1,2,3,4,5,6,7,8,9,10,11,12],(n:number)=>{
          GridCol(){
            Button(n+'月').height(40).width('100%').fontSize(15).fontColor($r('app.color.brand'))
              .backgroundColor(this.period==='月'&&this.month===this.calendarYear+'-'+String(n).padStart(2,'0')?$r('app.color.brand_soft'):$r('app.color.surface'))
              .onClick(()=>this.viewMonth(this.calendarYear+'-'+String(n).padStart(2,'0'),'月'))
          }
        })
      }.width('100%')
      Row(){
        Button('回到本月').quietButton().backgroundColor(Color.Transparent).onClick(()=>this.viewMonth(dateText(Date.now()).slice(0,7),'月'))
        Blank()
        Button('查看全年').quietButton().onClick(()=>this.viewMonth(this.calendarYear+this.month.slice(4),'年'))
      }.width('100%')
    }.width('100%')
  }
  @Builder summaryPanel(){
    Column({space:10}){
      Row(){
        Row({space:5}){
          Text(this.month.slice(0,4)+'年'+(this.period==='年'?'':Number(this.month.slice(5))+'月'))
            .fontColor($r('app.color.ink')).fontSize(16).fontWeight(FontWeight.Medium)
          SymbolGlyph($r('sys.symbol.chevron_down')).fontSize(14).fontColor([$r('app.color.soft')])
            .rotate({angle:this.calendarOpen?180:0}).animation({duration:this.reduceMotion?0:180,curve:Curve.EaseOut})
        }.height(42).onClick(()=>this.showCalendar()).id('book-calendar')
        Blank()
        if(!this.calendarOpen){
          this.bookIcon('back','上一'+this.period,'period-prev',()=>this.stepBook(-1))
          this.bookIcon('chevron','下一'+this.period,'period-next',()=>this.stepBook(1))
        }
      }.width('100%')
      if(this.calendarOpen){this.monthGrid()}
      else{
        Row({space:7}){
          Text('¥').fontSize(this.compactBook?17:23).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).margin({bottom:3})
          Text(moneyText(this.overview().totals.balance)).fontWeight(FontWeight.Bold).fontColor($r('app.color.ink')).maxLines(1)
            .fontSize(this.compactBook?24:38).minFontSize(15).maxFontSize(this.compactBook?24:38).flexShrink(1).id('book-balance')
          Text(this.period==='年'?'本年结余':'本月结余').fontSize(13).fontColor($r('app.color.soft')).margin({bottom:4})
        }.width('100%').alignItems(VerticalAlign.Bottom)
        if(!this.compactBook){
          Row({space:12}){
            Column({space:4}){
              Row({space:5}){
                Column().width(6).height(6).borderRadius(6).backgroundColor($r('app.color.expense'))
                Text(this.period+'净支出').fontSize(13).fontColor($r('app.color.soft'))
              }
              Text('¥ '+moneyText(this.overview().totals.expense)).fontSize(17).minFontSize(12).maxFontSize(17).maxLines(1).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
            }.layoutWeight(1).alignItems(HorizontalAlign.Start)
            Divider().vertical(true).height(29).strokeWidth(0.5).color($r('app.color.divider')).margin({right:6})
            Column({space:4}){
              Row({space:5}){
                Column().width(6).height(6).borderRadius(6).backgroundColor($r('app.color.income'))
                Text(this.period+'收入').fontSize(13).fontColor($r('app.color.soft'))
              }
              Text('¥ '+moneyText(this.overview().totals.income)).fontSize(17).minFontSize(12).maxFontSize(17).maxLines(1).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
            }.layoutWeight(1).alignItems(HorizontalAlign.Start)
          }.padding({top:5}).width('100%')
          if(this.overviewBudget()){
            Row(){Text(this.overviewBudget()).fontSize(13).fontColor($r('app.color.brand'));Blank();this.uiGlyph('chevron',14,$r('app.color.soft'))}
            .width('100%').height(32).onClick(()=>this.navigate('预算'))
          }
        }
      }
    }.padding({top:10,bottom:20,left:20,right:14}).alignItems(HorizontalAlign.Start).width('100%')
      .backgroundColor($r('app.color.surface')).borderRadius(20)
  }
  @Builder dayPanel(day:DailyRows){
    Row({space:7}){
      Text(day.date).fontSize(15).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
      Text(day.week).fontSize(12).fontColor($r('app.color.soft'))
      Text(day.summary).layoutWeight(1).textAlign(TextAlign.End).fontSize(13).minFontSize(11).maxFontSize(13).maxLines(2).fontColor($r('app.color.soft'))
    }.width('100%').padding({left:5,right:5,top:10,bottom:9})
    Column(){
      ForEach(day.rows,(item:LedgerRecord,index:number)=>{
        if(index){Divider().color($r('app.color.divider')).width('84%')}
        this.billRow(item)
      },(item:LedgerRecord)=>item.entity_id)
    }.alignItems(HorizontalAlign.End).width('100%').backgroundColor($r('app.color.surface')).borderRadius(20).padding({left:14,right:14,top:2,bottom:2})
  }
  @Builder emptyBookContent(){
    Text(this.period==='年'?'本年还没有流水':'本月还没有流水').fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
    Text(this.sideDock?'点击左侧「记一笔」开始记录':'点击下方「记一笔」开始记录').fontSize(14).fontColor($r('app.color.soft'))
  }
  @Builder emptyBookImport(){
    Button('导入').id('empty-book-import').quietButton().height(42).onClick(()=>this.navigate('智能导入'))
  }
  @Builder book() {
    this.bookHeader()
    GridRow({columns:{xs:1,sm:5},breakpoints:{value:[this.sideDock?'615vp':'680vp'],reference:BreakpointsReference.ComponentSize},gutter:{x:18,y:12}}){
      GridCol({span:{xs:1,sm:2}}){
        Column(){
          this.summaryPanel()
          this.bookTools()
        }.width('100%')
      }
      GridCol({span:{xs:1,sm:3}}){
        Column(){
          if(this.overview().count===0){
            if(this.shortBookWindow){
              Row({space:12}){
                Column({space:6}){this.emptyBookContent()}.layoutWeight(1).alignItems(HorizontalAlign.Start)
                this.emptyBookImport()
              }.padding(18).width('100%').backgroundColor($r('app.color.surface')).borderRadius(26)
            }else{
              Column({space:12}){
                Column(){SymbolGlyph($r('sys.symbol.book_pages')).fontSize(28).fontColor([$r('app.color.brand')])}.width(54).height(54).borderRadius(27).backgroundColor($r('app.color.brand_soft')).justifyContent(FlexAlign.Center)
                this.emptyBookContent()
                this.emptyBookImport()
              }.margin({top:this.sideDock?0:4}).padding(28).width('100%').backgroundColor($r('app.color.surface')).borderRadius(20)
            }
          }else{
            ForEach(this.overview().days,(day:DailyRows)=>{this.dayPanel(day)},(day:DailyRows)=>this.overviewKey+'-'+this.activeFamilyID+'-'+day.key)
            if(this.overview().count>this.billLimit){
              Button('加载更多').quietButton().width('100%').margin({top:16}).onClick(()=>this.billLimit+=100)
            }
          }
        }.width('100%')
      }
    }.width('100%')
  }
  private calendarSource?:Ledger;
  private calendarCache?:PlannerMonth;
  private calendarKey:string='';
  @State plannerPeriod:string=chinaDay().slice(0,7);
  @State plannerSelected:number=1;
  @State budgetPoint:number=0;
  private calendarFor(month:string):PlannerMonth {
    const key=JSON.stringify([this.ledgerID,this.displayLedger.state.clock,month]);
    if(!this.calendarCache||this.calendarSource!==this.displayLedger||this.calendarKey!==key){
      this.calendarCache=plannerMonth(this.displayLedger,this.ledgerID,month);
      this.calendarKey=key;this.calendarSource=this.displayLedger;
    }
    return this.calendarCache;
  }
  private calendarPeriod(month:string):void {
    try{
      const target=this.calendarFor(month);
      this.plannerSelected=defaultPlannerDay(target,this.planToday());
      this.plannerPeriod=month;this.billLimit=100;
      if(this.page!=='记账日历')this.navigate('记账日历');
    }catch{this.toast('请检查本月数据与金额范围');}
  }
  private turnCalendar(n:number):void{
    try{this.calendarPeriod(shiftOverviewMonth(this.plannerPeriod,'月',n));}
    catch{this.toast('已到可查看的日期范围');}
  }
  private selectedPlannerDay():PlannerDay {
    const month=this.calendarFor(this.plannerPeriod);
    return month.days[this.plannerSelected-1]||month.days[0];
  }
  private plannerLabel(d:PlannerDay):string {
    return d.date+'，'+d.rows.length+' 笔'+(d.totals.count?'，净支出 '+moneyText(d.totals.expense)+'，收入 '+moneyText(d.totals.income):'');
  }
  @Builder journalCalendar(){
    this.header('记账日历',true)
    Column({space:12}){
      Row({space:6}){
        Button({type:ButtonType.Circle}){this.periodArrow(true)}.width(44).height(44).backgroundColor(Color.Transparent).accessibilityText('日历上一月').onClick(()=>this.turnCalendar(-1))
        Text(this.plannerPeriod).fontSize(17).fontWeight(FontWeight.Medium).textAlign(TextAlign.Center).layoutWeight(1).fontColor($r('app.color.ink'))
        Button({type:ButtonType.Circle}){this.periodArrow(false)}.width(44).height(44).backgroundColor(Color.Transparent).accessibilityText('日历下一月').onClick(()=>this.turnCalendar(1))
        Button('今天').quietButton().height(42).fontSize(14).onClick(()=>this.calendarPeriod(this.planToday().slice(0,7)))
      }.width('100%')
      Row(){
        ForEach(['一','二','三','四','五','六','日'],(day:string)=>{
          Text(day).layoutWeight(1).textAlign(TextAlign.Center).fontSize(13).fontColor($r('app.color.soft'))
        })
      }.width('100%')
      GridRow({columns:7,gutter:{x:3,y:4}}){
        ForEach(this.calendarFor(this.plannerPeriod).days,(d:PlannerDay)=>{
          GridCol({offset:d.day===1?this.calendarFor(this.plannerPeriod).firstColumn:0}){
            Column({space:5}){
              Text(String(d.day)).fontSize(16).fontWeight(this.plannerSelected===d.day?FontWeight.Bold:FontWeight.Medium)
                .fontColor(d.date===this.planToday()||this.plannerSelected===d.day?$r('app.color.brand'):$r('app.color.ink'))
              Row({space:3}){
                if(d.totals.expense!==0){Column().height(5).width(5).borderRadius(3).backgroundColor($r('app.color.expense'))}
                if(d.totals.income!==0){Column().height(5).width(5).borderRadius(3).backgroundColor($r('app.color.income'))}
                if(d.rows.length>0&&!d.totals.expense&&!d.totals.income){Column().height(5).width(5).borderRadius(3).backgroundColor($r('app.color.faint'))}
              }.height(5)
            }.width('100%').height(44).justifyContent(FlexAlign.Center).borderRadius(13)
              .backgroundColor(this.plannerSelected===d.day?$r('app.color.brand_soft'):Color.Transparent)
              .accessibilityText(this.plannerLabel(d)).id('calendar-'+d.date)
              .onClick(()=>{this.plannerSelected=d.day;this.billLimit=100;})
          }
        },(d:PlannerDay)=>JSON.stringify([d.date,this.ledgerID,this.displayLedger.state.clock,this.plannerLabel(d)]))
      }.width('100%')
      Row({space:14}){
        Text('● 净支出').fontSize(12).fontColor($r('app.color.expense'))
        Text('● 收入').fontSize(12).fontColor($r('app.color.income'))
        Text('● 转账或相抵').fontSize(12).fontColor($r('app.color.soft'))
      }
    }.glassPanel().padding(14)
    Row({space:10}){
      Text(this.selectedPlannerDay().date+' · '+this.selectedPlannerDay().rows.length+' 笔').fontColor($r('app.color.ink')).fontSize(15).fontWeight(FontWeight.Medium)
      Text('净支出 ¥'+moneyText(this.selectedPlannerDay().totals.expense)+'   收入 ¥'+moneyText(this.selectedPlannerDay().totals.income))
        .textAlign(TextAlign.End).layoutWeight(1).fontSize(13).fontColor($r('app.color.soft'))
    }.width('100%').padding({top:18,bottom:12})
    ForEach([this.selectedPlannerDay()],(d:PlannerDay)=>{this.billList(d.rows)},(d:PlannerDay)=>JSON.stringify([d.date,this.ledgerID,this.displayLedger.state.clock]))
  }
  private budgetCursor():PlannerDay {
    const m=this.calendarFor(this.budgetMonth);
    const today=this.planToday();
    const fallback=today.startsWith(this.budgetMonth)?Number(today.slice(8)):m.days.length;
    return m.days[this.budgetPoint-1]||m.days[fallback-1];
  }
  private trendAmount(d:PlannerDay):string {
    const total=this.budgetTotal().budget;
    const more=total?total.amountMinor-d.spent:0;
    return '累计 ¥'+moneyText(d.spent)+(total?(more<0?'   超出 ¥':'   剩余 ¥')+moneyText(Math.abs(more)):'');
  }
  @Builder budgetTimeline(){
    Column({space:10}){
      Row(){
        Text('预算使用趋势').layoutWeight(1).fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
        Text(this.budgetCursor().day+' 日').fontSize(14).fontWeight(FontWeight.Medium).fontColor($r('app.color.brand'))
      }.width('100%')
      Text(this.trendAmount(this.budgetCursor())).fontSize(15).fontColor($r('app.color.ink')).width('100%')
      Row({space:2}){
        ForEach(this.calendarFor(this.budgetMonth).days,(d:PlannerDay)=>{
          Column(){
            Column().height(Math.max(2,d.spent*72/Math.max(1,this.calendarFor(this.budgetMonth).peak))).width('100%').borderRadius(4)
              .backgroundColor(d.spent>(this.budgetTotal().budget?.amountMinor||Number.MAX_SAFE_INTEGER)?$r('app.color.expense'):d.spent?$r('app.color.brand'):$r('app.color.divider'))
          }.justifyContent(FlexAlign.End).height(76).layoutWeight(1).opacity(d.day===this.budgetCursor().day?1:0.45)
            .accessibilityText(d.day+'日 '+this.trendAmount(d)).onClick(()=>this.budgetPoint=d.day)
        },(d:PlannerDay)=>JSON.stringify([d.date,this.ledgerID,d.spent,this.calendarFor(this.budgetMonth).peak,this.budgetTotal().budget?.amountMinor]))
      }.width('100%')
      Row(){
        Text('1 日').fontSize(12).fontColor($r('app.color.soft'))
        Slider({value:this.budgetCursor().day,min:1,max:this.calendarFor(this.budgetMonth).days.length,step:1})
          .layoutWeight(1).selectedColor($r('app.color.brand')).onChange((n:number)=>this.budgetPoint=Math.round(n))
        Text(this.calendarFor(this.budgetMonth).days.length+' 日').fontSize(12).fontColor($r('app.color.soft'))
      }.width('100%')
      Text('当日净计入 ¥'+moneyText(this.budgetCursor().budgetDelta)+' · 仅按已记录的流水累计').fontSize(12).fontColor($r('app.color.soft')).width('100%')
    }.glassPanel().margin({top:14})
  }
  private breakdownKey:string='';
  private breakdownData?:PeriodStatistics;
  private breakdownLedger?:Ledger;
  breakdown():PeriodStatistics{
    const k=JSON.stringify([this.ledgerID,this.displayLedger.state.clock,this.statsDate,this.statsPeriod,this.statsDirection]);
    if(!this.breakdownData||this.breakdownLedger!==this.displayLedger||this.breakdownKey!==k){
      this.breakdownData=periodStatistics(this.displayLedger,this.ledgerID,this.statsDate,this.statsPeriod,this.statsDirection);
      this.breakdownLedger=this.displayLedger;this.breakdownKey=k;
    }
    return this.breakdownData;
  }
  categoryBreakdown():CategoryAmount{
    const c=this.breakdown().categories.find((a:CategoryAmount)=>a.id===this.statsCategory);
    if(c)return c;
    return {id:this.statsCategory,name:this.categoryLabel(this.statsCategory),minor:0,share:0,rows:[]};
  }
  nextPeriod(n:number):void{
    const d=movePeriod(this.statsDate,this.statsPeriod,n);
    if(d<'1901-01-01'||d>'2099-12-31'){this.toast('已到可查看的日期范围');return;}
    this.statsDate=d;
  }
  private chartSource?:PeriodStatistics;
  private chartSlices?:RingBreakdown;
  slices():RingBreakdown {
    const source=this.breakdown();
    if(!this.chartSlices||this.chartSource!==source){
      this.chartSource=source;this.chartSlices=ringBreakdown(source.categories);
    }
    return this.chartSlices;
  }
  viewSlice(id:string):void {
    this.statsCategory=id;this.billLimit=100;this.navigate('分类明细');
  }
  shareKey(c:CategoryAmount):string {
    return JSON.stringify([this.statsDirection,this.statsPeriod,this.statsDate,this.ledgerID,c.id,c.name,c.share,c.minor,c.rows.length]);
  }
  @Builder statMetrics(t:Totals) {
    Column({space:5}){
      Text('净支出').fontColor($r('app.color.soft')).fontSize(13)
      Text('¥ '+moneyText(t.expense)).width('100%').maxLines(1).minFontSize(16).maxFontSize(33).fontWeight(FontWeight.Bold).fontColor($r('app.color.ink'))
      Row({space:16}){
        Column({space:4}){
          Text('收入').fontSize(13).fontColor($r('app.color.soft'))
          Text('¥ '+moneyText(t.income)).minFontSize(11).maxFontSize(18).width('100%').maxLines(1).fontColor($r('app.color.income')).fontWeight(FontWeight.Medium)
        }.alignItems(HorizontalAlign.Start).layoutWeight(1)
        Divider().vertical(true).height(30).color($r('app.color.divider'))
        Column({space:4}){
          Text('结余').fontSize(13).fontColor($r('app.color.soft'))
          Text('¥ '+moneyText(t.balance)).minFontSize(11).maxFontSize(18).width('100%').maxLines(1).fontColor(t.balance<0?$r('app.color.expense'):$r('app.color.brand')).fontWeight(FontWeight.Medium)
        }.alignItems(HorizontalAlign.Start).layoutWeight(1)
      }.width('100%').margin({top:10})
    }.width('100%').alignItems(HorizontalAlign.Start)
  }
  @Builder statRing(){
    Row({space:16}){
      Stack(){
        DataPanel({values:this.slices().values,max:0,type:DataPanelType.Circle})
          .width(112).height(112).strokeWidth(14).valueColors(this.slices().colors)
          .trackBackgroundColor($r('app.color.field')).closeEffect(true)
        Column({space:1}){
          Text(String(this.slices().count)).fontSize(23).fontColor($r('app.color.ink')).fontWeight(FontWeight.Bold)
          Text('分类').fontSize(12).fontColor($r('app.color.soft'))
        }
      }.width(112).height(112).accessibilityText('共 '+this.slices().count+' 个正值分类')
      Column(){
        ForEach(this.slices().legend,(c:CategoryAmount)=>{
          Row({space:7}){
            Column().width(8).height(8).borderRadius(8).backgroundColor(chartColor(c.name))
            Text(c.name.slice(c.name.lastIndexOf('/')+1)).fontSize(14).maxLines(2).textOverflow({overflow:TextOverflow.Ellipsis}).fontColor($r('app.color.ink')).layoutWeight(1)
            Text(chartShare(c.share)).fontSize(13).fontColor($r('app.color.ink')).fontWeight(FontWeight.Medium)
          }.width('100%').constraintSize({minHeight:40}).onClick(()=>this.viewSlice(c.id)).accessibilityText('查看'+c.name+'明细，'+chartShare(c.share))
        },(c:CategoryAmount)=>this.shareKey(c))
        if(this.slices().count>3){
          Text('另有 '+(this.slices().count-3)+' 个分类').fontSize(12).fontColor($r('app.color.faint')).margin({top:4})
        }
      }.layoutWeight(1).alignItems(HorizontalAlign.Start)
    }.width('100%')
  }
  @Builder trendColumns(bars:SignedBar[],year:string,report:boolean,negativeExpense:boolean){
    Row(){
      ForEach(bars,(bar:SignedBar,i:number)=>{
        Column({space:0}){
          Column(){
            if(bar.value>0){
              Column().width('56%').height(bar.height).borderRadius(5).backgroundColor($r('app.color.brand'))
                .animation({duration:this.reduceMotion?0:280,curve:Curve.EaseOut})
            }
          }.height(bar.above).width('100%').justifyContent(FlexAlign.End)
          Divider().color($r('app.color.divider')).strokeWidth(1)
          Column(){
            if(bar.value<0){
              Column().width('56%').height(bar.height).borderRadius(5).backgroundColor(negativeExpense?$r('app.color.income'):$r('app.color.expense'))
                .animation({duration:this.reduceMotion?0:280,curve:Curve.EaseOut})
            }
          }.height(bar.below).width('100%').justifyContent(FlexAlign.Start)
          Text(String(i+1)).fontColor($r('app.color.soft')).fontSize(12).margin({top:7})
        }.layoutWeight(1).accessibilityText((i+1)+'月 '+moneyText(bar.value)+' 元')
          .onClick(()=>{
            const day=year+'-'+String(i+1).padStart(2,'0');
            if(report)this.advancedMonth=day;
            else{this.statsDate=day+'-01';this.statsPeriod='月';}
          })
      },(b:SignedBar,i:number)=>JSON.stringify([i,year,b.value,b.above,b.height,negativeExpense]))
    }.width('100%')
  }
  @Builder stats() {
    this.header('统计')
    GridRow({columns:{xs:1,sm:2},breakpoints:{value:[this.sideDock?'615vp':'680vp'],reference:BreakpointsReference.ComponentSize},gutter:{x:18,y:12}}){
      GridCol(){
        Column(){
          Row({space:12}){
            Row({space:3}){
              ForEach(['周','月','年'],(unit:string)=>{
                Button(unit).height(36).layoutWeight(1).fontSize(15).fontWeight(FontWeight.Medium)
                  .fontColor(this.statsPeriod===unit?$r('app.color.brand_deep'):$r('app.color.soft'))
                  .backgroundColor(this.statsPeriod===unit?$r('app.color.surface'):Color.Transparent)
                  .animation({duration:this.reduceMotion?0:180,curve:Curve.EaseOut})
                  .onClick(()=>this.statsPeriod=unit)
              },(unit:string)=>unit)
            }.padding(4).borderRadius(23).backgroundColor($r('app.color.segment')).layoutWeight(1)
            Button('今天').height(44).width(74).fontSize(15).fontColor($r('app.color.brand')).backgroundColor($r('app.color.surface')).onClick(()=>this.statsDate=chinaDay())
          }.width('100%').margin({bottom:14})
          Column({space:14}){
            Row({space:6}){
              Button({type:ButtonType.Circle}){this.periodArrow(true)}.width(44).height(44).backgroundColor(Color.Transparent).accessibilityText('上一'+this.statsPeriod).onClick(()=>this.nextPeriod(-1))
              Text(this.breakdown().range.label).textAlign(TextAlign.Center).fontColor($r('app.color.ink')).fontWeight(FontWeight.Medium).layoutWeight(1).fontSize(16)
              Button({type:ButtonType.Circle}){this.periodArrow(false)}.width(44).height(44).backgroundColor(Color.Transparent).accessibilityText('下一'+this.statsPeriod).onClick(()=>this.nextPeriod(1))
            }.width('100%')
            Divider().color($r('app.color.divider'))
            ForEach([this.breakdown().totals],(t:Totals)=>{this.statMetrics(t)},(t:Totals)=>JSON.stringify(t))
          }.glassPanel().alignItems(HorizontalAlign.Start)
          Row({space:12}){
            Text(this.statsDirection==='EXPENSE'?'支出构成':'收入构成').fontSize(18).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1)
            Row({space:3}){
              Button('净支出').ballChoiceStyle(this.statsDirection==='EXPENSE').height(34).onClick(()=>this.statsDirection='EXPENSE')
              Button('收入').ballChoiceStyle(this.statsDirection==='INCOME').height(34).onClick(()=>this.statsDirection='INCOME')
            }.width(160)
          }.width('100%').margin({top:18,bottom:12})
          if(this.statsPeriod==='年'){
            Column({space:12}){
              Text(this.statsDirection==='EXPENSE'?'每月净支出趋势':'每月收入趋势').fontSize(15).fontColor($r('app.color.ink')).fontWeight(FontWeight.Medium)
              ForEach([this.breakdown().trend],(values:number[])=>{
                this.trendColumns(signedBars(values),this.statsDate.slice(0,4),false,true)
              },(v:number[])=>JSON.stringify([this.statsDate,this.statsDirection,v]))
              Text(this.statsDirection==='EXPENSE'?'点柱形查看该月。绿色表示退款大于当月支出。':'点柱形查看该月的收入分类。').fontSize(13).fontColor($r('app.color.soft'))
            }.glassPanel().alignItems(HorizontalAlign.Start).margin({bottom:12})
          }
          if(this.slices().count){
            Column({space:12}){
              this.statRing()

            }.glassPanel().margin({bottom:10})
          }
        }.width('100%')
      }
      GridCol(){
        Column(){
          Column(){
            if(!this.breakdown().categories.length){
              Column({space:10}){
                SymbolGlyph($r('sys.symbol.data_proportion')).fontSize(32).fontColor([$r('app.color.brand')])
                Text('这一期间暂无相关账单').fontSize(16).fontColor($r('app.color.ink')).fontWeight(FontWeight.Medium)
                Text('可切换周期或收支类型查看其他记录').fontSize(13).fontColor($r('app.color.soft'))
              }.padding({top:18,bottom:18}).width('100%')
            }
            ForEach(this.breakdown().categories,(c:CategoryAmount,index:number)=>{
              if(index>0){Divider().color($r('app.color.divider'))}
              Row({space:12}){
                this.categoryArt(c.name,36,this.categoryImageID(c.id))
                Column({space:6}){
                  Row({space:8}){
                    Text(c.name).layoutWeight(1).maxLines(2).textOverflow({overflow:TextOverflow.Ellipsis}).fontColor($r('app.color.ink')).fontSize(15)
                    Text('¥ '+moneyText(c.minor)).minFontSize(11).maxFontSize(16).maxLines(1).constraintSize({maxWidth:'57%'}).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
                    this.uiGlyph('chevron',14,$r('app.color.faint'))
                  }.width('100%')
                  Row({space:10}){
                    Stack({alignContent:Alignment.Start}){
                      if(c.share>0){Column().width(c.share+'%').height(6).borderRadius(3).backgroundColor(chartColor(c.name))}
                    }.height(6).layoutWeight(1).borderRadius(3).backgroundColor($r('app.color.field'))
                    Text(chartShare(c.share)).fontSize(12).fontColor($r('app.color.soft')).width(50).textAlign(TextAlign.End)
                  }.width('100%')
                }.layoutWeight(1)
              }.padding({top:14,bottom:14}).width('100%').onClick(()=>this.viewSlice(c.id))
            },(c:CategoryAmount,index:number)=>index+'-'+this.shareKey(c))
          }.glassPanel().padding({top:5,bottom:5,left:16,right:16})
          Button('记账日历').id('stats-calendar').quietButton().width('100%').margin({top:14}).onClick(()=>this.calendarPeriod(this.statsDate.slice(0,7)))
          Button('高级统计与年度报告').quietButton().width('100%').margin({top:14}).onClick(()=>this.openAdvanced())
          this.hint('转账不计收支，关联退款在到账日抵扣原分类。占比仅统计净额为正的分类。')
        }.width('100%')
      }
    }.width('100%')
  }
  @Builder statisticsDetail(){
    this.header(this.categoryBreakdown().name,true)
    Column({space:9}){
      Text(this.breakdown().range.label+'  ·  '+this.categoryBreakdown().rows.length+' 笔').fontSize(14).fontColor($r('app.color.soft'))
      Text((this.statsDirection==='EXPENSE'?'净支出':'收入')+'  ¥ '+moneyText(this.categoryBreakdown().minor)).fontSize(23).fontWeight(FontWeight.Bold).fontColor($r('app.color.ink'))
      if(this.categoryBreakdown().share>0){
        Text('分类占比 '+chartShare(this.categoryBreakdown().share)).fontSize(13).fontColor($r('app.color.brand_deep'))
      }
      if(this.statsDirection==='EXPENSE'){this.hint('明细中带加号的关联退款已冲减该分类支出。')}
    }.glassPanel().alignItems(HorizontalAlign.Start).margin({bottom:14})
    this.billList(this.categoryBreakdown().rows)
  }

  @Builder input($$:FieldBinding) {
    Column({space:8}){Text($$.label).fontSize(13).fontColor($r('app.color.faint'));TextInput({text:$$.value,placeholder:$$.label==='交易时间'?'YYYY-MM-DD HH:mm:ss':$$.label==='金额（元）'?'0.00':$$.label==='NAS 地址'?'https://':$$.label==='提醒名称'?'例如 房租':''}).id($$.controlID||($$.label==='交易时间'?'日期时间 YYYY-MM-DD HH:mm:ss':$$.label)).type($$.label==='金额（元）'?InputType.NUMBER_DECIMAL:InputType.Normal).enterKeyType(EnterKeyType.Done).onSubmit(()=>this.getUIContext().getFocusController().clearFocus()).height(48).borderRadius(14).backgroundColor($r('app.color.field')).fontColor($r('app.color.ink')).placeholderColor($r('app.color.faint')).enabled(!this.busy).onChange($$.change)}.width('100%').alignItems(HorizontalAlign.Start)
  }
  private categorySymbol(name:string,icon:string):string {
    if(icon)return icon==='tag'?'':icon;
    const row=this.displayLedger.active('category').find((c:LedgerRecord)=>str(c,'ledger_id')===this.ledgerID&&this.displayLedger.categoryPath(c)===name);
    const stored=row?str(row,'icon'):'';
    return stored==='tag'?'':stored;
  }
  categoryAsset(name:string,icon:string=''):Resource|undefined {
    const symbol=this.categorySymbol(name,icon);
    return categoryImage(symbol||name);
  }
  private categoryGlyph(name:string,icon:string):string {
    const parts=name.replace(/／/g,'/').split('/');
    return this.categorySymbol(name,icon)||(name==='未分类'?'…':Array.from(parts[parts.length-1])[0]||'＋');
  }
  @Builder categoryArt(name:string,size:number=28,icon:string='') {
    if(this.categoryAsset(name,icon)){Image(this.categoryAsset(name,icon)!).width(size).height(size).objectFit(ImageFit.Contain)}
    else{Text(this.categoryGlyph(name,icon)).fontSize(size*0.57).maxLines(1).fontColor($r('app.color.soft')).width(size).height(size).textAlign(TextAlign.Center).backgroundColor($r('app.color.field')).borderRadius(size*0.27)}
  }
  @Builder categorySymbols(edit:boolean){
    GridRow({columns:{xs:6,sm:8,md:8,lg:12},gutter:{x:6,y:8}}){
      ForEach(['🍚', '🍜', '🍲', '🧋', '☕', '🍺', '🍰', '🍪', '🛵', '🚗', '🚕', '🚄', '✈️', '⛽', '🛍️', '👕', '💄', '🖥️', '📱', '📦', '🏠', '🔑', '💡', '🛋️', '🎮', '🎬', '⚽', '🏋️', '💊', '🦷', '🎓', '📚', '🍼', '🧸', '🐱', '🐶', '🧳', '🏨', '🎫', '🎁', '🧧', '💳', '💰', '🚨', '🧾', '🐾', '🏥', '🛒'],(glyph:string)=>{
        GridCol(){
          Button(glyph).height(42).width('100%').fontSize(22).borderRadius(13)
            .backgroundColor((edit?this.categoryEditIcon:this.categoryNewIcon)===glyph?$r('app.color.brand_soft'):$r('app.color.field'))
            .onClick(()=>{if(edit)this.categoryEditIcon=glyph;else this.categoryNewIcon=glyph;})
        }
      },(glyph:string)=>glyph)
    }.width('100%')
    Row({space:8}){
      TextInput({text:edit?this.categoryEditIcon:this.categoryNewIcon,placeholder:'输入表情或保留默认图标'}).layoutWeight(1).height(46).borderRadius(14).backgroundColor($r('app.color.field')).maxLength(8)
        .onChange((v:string)=>{if(edit)this.categoryEditIcon=v;else this.categoryNewIcon=v;})
      Button('用默认').quietButton().height(42).fontSize(14).onClick(()=>{if(edit)this.categoryEditIcon='';else this.categoryNewIcon='';})
    }.width('100%')
  }
  @Builder categoryEditor(){
    this.header('编辑分类',true)
    Column({space:16}){
      Row({space:14}){
        ForEach([this.categoryEditName+'|'+this.categoryEditIcon],(stamp:string)=>{
          this.categoryArt(this.categoryEditName,48,this.categoryEditIcon||'tag')
        },(stamp:string)=>stamp)
        Column(){this.input({label:'分类名称',value:this.categoryEditName,change:(v:string)=>this.categoryEditName=v})}.layoutWeight(1)
      }.width('100%')
      Text('分类图标').fontSize(16).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
      this.categorySymbols(true)
      this.hint('修改名称或图标后，历史账单仍归入这个分类。')
      Button('保存分类').actionButton().width('100%').enabled(!this.busy).onClick(()=>this.run(async()=>{
        await this.store.update((l:Ledger)=>editCategory(l,this.categoryEditID,this.categoryEditName,this.categoryEditIcon.trim()));
        this.categoryQuery='';this.navigate('分类管理',true);this.toast('分类已保存');
      }))
      Button('停用这个分类').quietButton().backgroundColor(Color.Transparent).width('100%').fontColor($r('app.color.expense')).onClick(()=>this.run(async()=>{
        const choice=await this.protectedDialog({title:'停用这个分类？',message:'停用后可从回收站恢复。已关联账单、规则或预算的分类会保留。',buttons:[{text:'取消',color:'#65717F'},{text:'停用',color:'#C9482F'}]});
        if(choice.index!==1)return;
        await this.store.update((l:Ledger)=>archiveCategory(l,this.categoryEditID));
        if(this.categoryParent===this.categoryEditID)this.categoryParent='';
        this.navigate('分类管理',true);this.toast('已停用，可从回收站恢复');
      }))
    }.glassPanel().alignItems(HorizontalAlign.Start)
  }
  private openAmountCalculator(original:boolean):void {
    this.getUIContext().getFocusController().clearFocus();
    this.amountExpression=original?this.fxOriginal:this.amount;this.amountReplace=true;
    this.amountPanel=original?'original':'calc';
  }
  private calculateKey(key:string):void {
    if(key==='清空')this.amountExpression='';
    else if(key==='⌫')this.amountExpression=this.amountExpression.slice(0,-1);
    else if(this.amountReplace&&/^[0-9.(]$/.test(key))this.amountExpression=key;
    else if(this.amountExpression.length<160)this.amountExpression+=key;
    this.amountReplace=false;
  }
  private calculationPreview():string {
    try{return '= '+calculateAmount(this.amountExpression);}catch(e){return (e as Error).message;}
  }
  private applyCalculation():void {
    try{
      const value=calculateAmount(this.amountExpression);
      if(this.amountPanel==='original'){this.fxOriginal=value;this.amountPanel='fx';}
      else{this.amount=value;this.amountPanel='';}
    }catch(e){this.toast((e as Error).message);}
  }
  private openFX():void {
    this.getUIContext().getFocusController().clearFocus();
    this.fxCode=this.fxSuggestion;this.fxOriginal=this.fxSuggestedAmount;
    this.fxRate='';this.fxSource='手动汇率';this.fxDay='';this.fxActual='';this.fxSettled=false;
    if(this.fxJson){
      try{
        const f=parseConversion(this.fxJson,this.fxBase);
        this.fxCode=f.currency;this.fxOriginal=f.originalAmount;this.fxRate=f.rateToCny;
        this.fxSource=f.source;this.fxDay=f.rateDate;this.fxSettled=f.kind==='SETTLED';
        if(this.fxSettled)this.fxActual=moneyText(f.baseAmountMinor);
      }catch{this.toast('外币信息异常，请重新核对');}
    }
    this.amountPanel='fx';
  }
  private changeFXCode(index:number):void {
    if(this.fxCode===FX_CODES[index])return;
    this.fxCode=FX_CODES[index];this.fxRate='';this.fxDay='';this.fxActual='';this.fxSettled=false;this.fxSource='手动汇率';
  }
  private fxTransactionDay():string {
    const at=parseDate(this.time);if(!at)throw new Error('请先填写有效交易时间');
    return dateText(at).slice(0,10);
  }
  private fxConversion():CurrencyConversion {
    const day=this.fxTransactionDay();
    if(this.fxSettled)return convertAmount(this.fxCode,this.fxOriginal,'',day,parseMoney(this.fxActual));
    return convertAmount(this.fxCode,this.fxOriginal,this.fxRate,this.fxDay||day,0,this.fxSource);
  }
  private fxPreview():string {
    try{return (this.fxSettled?'实际入账':'折合人民币')+' ¥'+moneyText(this.fxConversion().baseAmountMinor);}
    catch(e){return (e as Error).message;}
  }
  private applyFX():void {
    try{
      const f=this.fxConversion();
      this.fxJson=JSON.stringify(f);this.fxBase=f.baseAmountMinor;this.amount=moneyText(f.baseAmountMinor);this.amountPanel='';
    }catch(e){this.toast((e as Error).message);}
  }
  private amountIssue():string {
    if(this.amountPanel)return '请先使用或收起金额工具';
    if(this.fxRequired&&!this.fxJson)return '请先核对币种与折合金额';
    if(this.fxJson){
      try{parseConversion(this.fxJson,parseMoney(this.amount));}catch{return '金额或币种已变化，请重新核对外币换算';}
    }
    return '';
  }
  private async fetchFX():Promise<void> {
    await this.run(async()=>{
      const code=this.fxCode,day=this.fxTransactionDay(),id=this.pendingID;
      const quote=await referenceRate(code,day);
      if(this.page!=='记一笔'||this.pendingID!==id||this.fxCode!==code||this.amountPanel!=='fx'||day!==this.fxTransactionDay())return;
      this.fxRate=String(quote.rate);this.fxDay=quote.date;this.fxSource='Frankfurter';this.fxSettled=false;
    });
  }
  @Builder amountTools(){
    if(!this.amountPanel){
      Row({space:10}){
        Button('计算器').id('calculator.open').quietButton().layoutWeight(1).onClick(()=>this.openAmountCalculator(false))
        Button(this.fxRequired&&!this.fxJson?'核对币种':this.fxJson?'查看换算':'外币换算').id('fx.open').quietButton().layoutWeight(1).onClick(()=>this.openFX())
      }.width('100%')
      if(this.fxJson){this.hint(conversionLabel(this.fxJson,this.fxBase))}
      if(this.amountIssue()){Text(this.amountIssue()).fontColor($r('app.color.expense')).fontSize(14)}
    }else if(this.amountPanel==='fx'){
      Column({space:12}){
        Row(){
          Text('币种与换算').fontSize(18).layoutWeight(1)
          Button('收起').quietButton().onClick(()=>this.amountPanel='')
        }.width('100%')
        Select(FX_CODES.map((code:string,i:number):SelectOption=>({value:FX_NAMES[i]+' '+code}))).id('fx.code').optionField().width('100%')
          .value(this.fxCode?FX_NAMES[FX_CODES.indexOf(this.fxCode)]+' '+this.fxCode:'请选择币种').onSelect((i:number)=>this.changeFXCode(i))
        Row({space:10}){
          TextInput({text:this.fxOriginal,placeholder:'原币金额'}).id('fx.original').type(InputType.NUMBER_DECIMAL).height(48).layoutWeight(1).onChange((v:string)=>this.fxOriginal=v)
          Button('计算原币').quietButton().onClick(()=>this.openAmountCalculator(true))
        }.width('100%')
        if(this.fxCode&&this.fxCode!=='CNY'){
          Row(){
            Text('已有人民币实际扣款').fontSize(15).layoutWeight(1)
            Toggle({type:ToggleType.Switch,isOn:this.fxSettled}).id('fx.settled').selectedColor($r('app.color.brand')).onChange((v:boolean)=>{
              this.fxSettled=v;if(!v&&this.fxSource==='用户核对实付'){this.fxRate='';this.fxDay='';this.fxSource='手动汇率';}
            })
          }.width('100%')
          if(this.fxSettled){
            TextInput({text:this.fxActual,placeholder:'实际扣款（人民币）'}).id('fx.actual').type(InputType.NUMBER_DECIMAL).height(48).onChange((v:string)=>this.fxActual=v)
          }else{
            TextInput({text:this.fxRate,placeholder:'1 '+this.fxCode+' 折合人民币'}).id('fx.rate').type(InputType.NUMBER_DECIMAL).height(48).onChange((v:string)=>{this.fxRate=v;this.fxSource='手动汇率';this.fxDay='';})
            Text(this.fxSource+(this.fxDay?' · '+this.fxDay:'')+'。参考汇率与银行卡实际结算可能不同。').fontSize(13).fontColor($r('app.color.soft')).width('100%')
            Button(this.busy?'获取中…':'获取参考汇率').id('fx.fetch').quietButton().width('100%').onClick(()=>this.fetchFX())
            Text('仅在点上方按钮时向 Frankfurter 查询币种和日期，不发送金额或商户。').fontSize(12).fontColor($r('app.color.soft')).width('100%')
          }
        }
        Text(this.fxPreview()).fontSize(17).fontColor($r('app.color.brand_deep')).width('100%')
        Button('使用并返回核对').id('fx.use').actionButton().width('100%').onClick(()=>this.applyFX())
        if(this.fxJson&&!this.fxRequired){
          Button('移除外币信息，保留人民币金额').quietButton().width('100%').onClick(()=>{this.fxJson='';this.fxBase=0;this.amountPanel='';})
        }
      }.width('100%')
    }else{
      Column({space:8}){
        Row(){Text(this.amountExpression||'0').fontSize(24).maxLines(4).layoutWeight(1);Button('收起').quietButton().onClick(()=>this.amountPanel=this.amountPanel==='original'?'fx':'')}.width('100%')
        Text(this.calculationPreview()).fontSize(16).fontColor($r('app.color.brand_deep')).width('100%')
        GridRow({columns:4,gutter:{x:6,y:6}}){
          ForEach(['清空','(',')','⌫','7','8','9','÷','4','5','6','×','1','2','3','−','0','.','%','+'],(key:string)=>{
            GridCol(){Button(key).id('calculator.key.'+key).quietButton().width('100%').fontSize(key==='清空'?15:20).onClick(()=>this.calculateKey(key))}
          },(key:string)=>key)
        }.width('100%')
        Button('使用金额').id('calculator.use').actionButton().width('100%').onClick(()=>this.applyCalculation())
      }.width('100%')
    }
  }
  shiftBillDay(offset:number):void {
    try{this.time=billDay(parseDate(this.time),Date.now(),offset);this.creationCandidate='';}
    catch(e){this.toast((e as Error).message);}
  }
  chooseBillTime():void {
    const draft=this.pendingID,book=this.ledgerID,old=parseDate(this.time);
    this.getUIContext().getFocusController().clearFocus();
    if(this.privacyBlocked)return;
    if(this.privacyEnabled){
      this.protectedClockValue=old||parseDate(this.creationCandidate)||Date.now();
      this.protectedClock=true;return;
    }
    this.getUIContext().showDatePickerDialog({
      start:new Date(2000,0,1),end:new Date(2099,11,31),selected:new Date(old||parseDate(this.creationCandidate)||Date.now()),
      showTime:true,useMilitaryTime:true,onDateAccept:(value:Date)=>{if(this.privacyBlocked)return;
        if(this.page!=='记一笔'||this.pendingID!==draft||this.ledgerID!==book||this.busy)return;
        const d=new Date(value.getTime());
        d.setSeconds(old?new Date(old).getSeconds():0,0);
        this.time=dateText(d.getTime());this.creationCandidate='';
      }
    });
  }
  @State voucherOwner:string='';
  @State voucherItems:string[]=[];
  @State voucherPreview:string='';
  private voucherToken():string{
    if(this.privacyBlocked||!this.captureAppForeground||this.page!=='记一笔'||!this.editID||this.transitioning)
      throw new Error('请回到原账单并解锁后重试');
    return voucherKey(this.displayLedger,this.store.storageNamespace,this.ledgerID,this.activeFamilyID,
      this.activeFamilyID?this.familyProfile?.memberID||'':'',this.editID);
  }
  private closeVouchers():void{
    this.voucherPreview='';this.voucherItems=[];this.voucherOwner='';
  }
  private async voucherAction(action:string,name:string=''):Promise<void>{
    await this.run(async()=>{
      const token=this.voucherToken(),session=this.pendingID,nav=this.navigationToken;
      const guard=():void=>{
        if(session!==this.pendingID||nav!==this.navigationToken||this.voucherToken()!==token||
          (action!=='open'&&this.voucherOwner!==token))throw new Error('账单或页面已变化，请重新打开');
      };
      if(name&&!this.voucherItems.includes(name))throw new Error('请重新打开凭证');
      if(action==='add'){
        const uri=await this.ocr.chooseImage();
        if(!uri)return;
        guard();
        await storeVoucher(this.context(),token,uri,guard);
        this.toast('凭证已单独保存到本机');
      }else if(action==='export'){
        if(await exportVoucher(this.context(),token,name,guard))this.toast('已导出所选凭证');
        return;
      }else if(action==='remove'){
        const choice=await this.protectedDialog({
          title:'删除这张本机凭证？',message:'删除后无法恢复，原账单和相册中的图片保持不变。',
          buttons:[{text:'取消',color:'#65717F'},{text:'删除',color:'#C9482F'}]});
        if(choice.index!==1)return;
        guard();
        await unlinkVoucher(this.context(),token,name);
        this.voucherPreview='';this.toast('已删除此凭证');
      }
      const names=await voucherNames(this.context(),token);
      guard();
      this.voucherOwner=token;this.voucherItems=names;
    });
  }
  @Builder voucherPanel(){
    if(!this.voucherOwner){
      Button('管理本机凭证').id('voucher-open').quietButton().width('100%').margin({top:14})
        .enabled(!this.busy).onClick(()=>this.voucherAction('open'))
    }else if(!this.privacyBlocked&&this.captureAppForeground){
      Column({space:12}){
        Row(){
          Text('本机凭证 · '+this.voucherItems.length+' / 4').fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1)
          Button('收起').quietButton().height(36).fontSize(14).enabled(!this.busy).onClick(()=>this.closeVouchers())
        }.width('100%')
        Text('单独保存压缩图片，不随编辑撤销。仅此设备可见，不同步、不包含在账本备份中。')
          .fontSize(13).fontColor($r('app.color.soft')).lineHeight(20).width('100%')
        ForEach(this.voucherItems,(name:string,index:number)=>{
          Row({space:10}){
            Image(voucherURI(this.context(),this.voucherOwner,name)).objectFit(ImageFit.Cover).width(58).height(58).borderRadius(10)
              .accessibilityText('查看凭证 '+(index+1)).onClick(()=>this.voucherPreview=this.voucherPreview===name?'':name)
            Button(this.voucherPreview===name?'隐藏':'查看').quietButton().fontSize(14).height(40).layoutWeight(1).padding(2)
              .enabled(!this.busy).onClick(()=>this.voucherPreview=this.voucherPreview===name?'':name)
            Button('导出').quietButton().fontSize(14).height(40).layoutWeight(1).padding(2).enabled(!this.busy)
              .onClick(()=>this.voucherAction('export',name))
            Button('删除').quietButton().fontSize(14).height(40).layoutWeight(1).padding(2).backgroundColor(Color.Transparent)
              .fontColor($r('app.color.expense')).enabled(!this.busy).onClick(()=>this.voucherAction('remove',name))
          }.width('100%')
          if(this.voucherPreview===name){
            Image(voucherURI(this.context(),this.voucherOwner,name)).width('100%').objectFit(ImageFit.Contain)
              .borderRadius(12).onClick(()=>this.voucherPreview='')
          }
        },(name:string,index:number)=>name+'-'+index)
        if(this.voucherItems.length<4){
          Button('从相册添加凭证').quietButton().width('100%').id('voucher-add').enabled(!this.busy).onClick(()=>this.voucherAction('add'))
        }
      }.glassPanel().margin({top:14})
    }
  }
  @Builder editor() {
    Row(){
      Blank().width(44)
      Text(this.editID?'编辑账单':this.repeatSelection?'再记一笔':'记一笔').fontSize(21).fontWeight(FontWeight.Medium)
        .fontColor($r('app.color.ink')).layoutWeight(1).textAlign(TextAlign.Center)
      Button({type:ButtonType.Circle}){
        SymbolGlyph($r('sys.symbol.xmark')).fontSize(18).fontColor([$r('app.color.ink')])
      }.width(44).height(44).backgroundColor($r('app.color.surface')).id('entry-close')
        .accessibilityText('关闭').onClick(()=>this.onBackPress())
    }.height(68).width('100%')
    if(this.repeatSelection){this.hint('原账单已保留，请核对金额、日期和账户。确认后将额外记一笔。')}
    GridRow({columns:{xs:1,sm:1,md:2,lg:2},gutter:{x:16,y:14}}){
      GridCol(){
        Column({space:14}){
          Column({space:10}){
            Row({space:3}){
              Button('支出').quietButton().layoutWeight(1).height(40).borderRadius(20)
                .backgroundColor(this.entryDirection==='EXPENSE'?$r('app.color.surface'):Color.Transparent)
                .fontColor(this.entryDirection==='EXPENSE'?$r('app.color.brand_deep'):$r('app.color.soft'))
                .fontWeight(this.entryDirection==='EXPENSE'?FontWeight.Medium:FontWeight.Normal)
                .animation({duration:this.reduceMotion?0:155,curve:Curve.EaseOut})
                .enabled(!this.busy).onClick(()=>{this.entryDirection='EXPENSE';this.categoryID='';})
              Button('收入').quietButton().layoutWeight(1).height(40).borderRadius(20)
                .backgroundColor(this.entryDirection==='INCOME'?$r('app.color.surface'):Color.Transparent)
                .fontColor(this.entryDirection==='INCOME'?$r('app.color.brand_deep'):$r('app.color.soft'))
                .fontWeight(this.entryDirection==='INCOME'?FontWeight.Medium:FontWeight.Normal)
                .animation({duration:this.reduceMotion?0:155,curve:Curve.EaseOut})
                .enabled(!this.busy).onClick(()=>{this.entryDirection='INCOME';this.categoryID='';})
            }.padding(4).borderRadius(24).backgroundColor($r('app.color.field')).width('100%').constraintSize({maxWidth:252})
            Column(){
              Text('金额').fontSize(13).fontColor($r('app.color.soft'))
              Row({space:6}){
                Text('¥').fontSize(21).fontWeight(FontWeight.Medium).fontColor($r('app.color.soft'))
                TextInput({text:this.amount,placeholder:'0.00'}).id('金额（元）').type(InputType.NUMBER_DECIMAL)
                  .enterKeyType(EnterKeyType.Done).onSubmit(()=>this.getUIContext().getFocusController().clearFocus())
                  .fontSize(this.amount.length>10?23:this.amount.length>8?28:this.amount.length>6?34:44)
                  .fontWeight(FontWeight.Medium).fontColor(this.entryDirection==='INCOME'?$r('app.color.income'):$r('app.color.ink'))
                  .placeholderColor($r('app.color.faint')).placeholderFont({size:34,weight:FontWeight.Medium}).backgroundColor(Color.Transparent).padding(0).height(56)
                  .width(18+Math.max(this.amount.length,4)*(this.amount.length>10?14:this.amount.length>8?17:this.amount.length>6?20:26))
                  .constraintSize({maxWidth:'86%'}).textAlign(TextAlign.Center)
                  .enabled(!this.busy&&!this.amountPanel).onChange((v:string)=>this.amount=v)
              }.width('100%').justifyContent(FlexAlign.Center)
            }.width('100%')
            this.amountTools()
          }.glassPanel().padding(16)
          Column(){
            Row({space:10}){
              ForEach([this.categoryID+'|'+this.displayLedger.state.clock],(stamp:string)=>{
                this.categoryArt(this.categoryLabel(this.categoryID),30,this.displayLedger.find('category',this.categoryID)?.deleted?'tag':String(this.displayLedger.find('category',this.categoryID)?.values['icon']||'tag'))
              },(stamp:string)=>stamp)
              Text('分类').fontSize(15).fontColor($r('app.color.ink'))
              Text(this.categoryLabel(this.categoryID)).fontSize(14).fontColor($r('app.color.soft'))
                .layoutWeight(1).textAlign(TextAlign.End).maxLines(2).textOverflow({overflow:TextOverflow.Ellipsis})
              this.uiGlyph('chevron',16,$r('app.color.faint'))
            }.width('100%').constraintSize({minHeight:56}).padding({top:8,bottom:8})
              .enabled(!this.busy).onClick(()=>this.chooseCategory('记一笔',this.entryDirection))
            Divider().color($r('app.color.divider'))
            Row({space:10}){
              Column(){this.uiGlyph('wallet',21,$r('app.color.brand_deep'))}
                .width(30).height(30).borderRadius(10).backgroundColor($r('app.color.brand_soft')).justifyContent(FlexAlign.Center)
              Text('账户').fontSize(15).fontColor($r('app.color.ink'))
              Column({space:3}){
                Text(this.displayLedger.name('account',this.accountID)||'请选择').fontSize(14)
                  .fontColor(this.accountID?$r('app.color.soft'):$r('app.color.brand')).maxLines(2).textOverflow({overflow:TextOverflow.Ellipsis})
                Text(this.displayLedger.name('ledger',this.ledgerID)).fontSize(12).fontColor($r('app.color.faint'))
                  .maxLines(1).textOverflow({overflow:TextOverflow.Ellipsis})
              }.layoutWeight(1).alignItems(HorizontalAlign.End)
              this.uiGlyph('chevron',16,$r('app.color.faint'))
            }.width('100%').constraintSize({minHeight:60}).padding({top:9,bottom:9})
              .enabled(!this.busy).onClick(()=>this.navigate('账户选择'))
            if(this.reviewReason||this.categoryCandidates.length){
              Divider().color($r('app.color.divider'))
              Column({space:10}){
                if(this.reviewReason){
                  Text(this.reviewReason).fontSize(13).lineHeight(20).fontColor($r('app.color.soft')).width('100%')
                }
                if(this.categoryCandidates.length){
                  Flex({wrap:FlexWrap.Wrap}){
                    ForEach(this.categoryCandidates,(c:Candidate)=>{
                      Button(this.categoryLabel(c.categoryId)).quietButton().fontSize(13).height(40)
                        .constraintSize({maxWidth:'100%'}).margin({right:6,bottom:6})
                        .fontColor(c.categoryId===this.categoryID?$r('app.color.brand_deep'):$r('app.color.soft'))
                        .backgroundColor(c.categoryId===this.categoryID?$r('app.color.brand_soft'):$r('app.color.field'))
                        .onClick(()=>{this.categoryID=c.categoryId;this.categoryUserChosen=true;this.reviewReason=c.reason;})
                    },(c:Candidate)=>c.categoryId+'|'+c.reason)
                  }.width('100%')
                }
              }.width('100%').padding({top:12,bottom:6})
            }
          }.glassPanel().padding({left:16,right:16,top:4,bottom:4})
        }.width('100%')
      }
      GridCol(){
        Column({space:14}){
          this.input({label:'商户 / 名称',value:this.merchant,change:(v:string)=>this.merchant=v})
          if(this.creationCandidate&&!this.time){
            Column({space:8}){
              Text('只读到订单创建时间，请核对或手动填写支付时间。').fontSize(13).lineHeight(20)
                .fontColor($r('app.color.soft')).width('100%')
              Button('确认使用 '+this.creationCandidate).quietButton().id('time.acceptCandidate')
                .fontSize(14).padding({left:4,right:4}).width('100%').onClick(()=>{this.time=this.creationCandidate;this.creationCandidate='';})
            }.width('100%')
          }
          this.input({label:'交易时间',value:this.time,change:(v:string)=>this.time=v})
          Row({space:8}){
            Button('今天').quietButton().fontSize(14).height(40).layoutWeight(1).enabled(!!parseDate(this.time)).onClick(()=>this.shiftBillDay(0))
            Button('昨天').quietButton().fontSize(14).height(40).layoutWeight(1).enabled(!!parseDate(this.time)).onClick(()=>this.shiftBillDay(-1))
            Button('选择日期时间').quietButton().fontSize(14).height(40).padding({left:10,right:10}).layoutWeight(1.65).id('bill-clock').onClick(()=>this.chooseBillTime())
          }.width('100%')
          this.input({label:'备注',value:this.note,change:(v:string)=>this.note=v})
          this.input({label:'标签（逗号分隔）',value:this.tags,change:(v:string)=>this.tags=v})
          Row(){
            Text('不计入预算').fontSize(15).fontColor($r('app.color.ink')).layoutWeight(1)
            Toggle({type:ToggleType.Switch,isOn:this.excludeBudget}).selectedColor($r('app.color.brand')).onChange((v:boolean)=>this.excludeBudget=v)
          }.width('100%')
          Divider().color($r('app.color.divider'))
          if(this.canContinueEntry()){
            Row(){
              Text('保存后接着记').fontSize(15).fontColor($r('app.color.ink')).layoutWeight(1)
              Toggle({type:ToggleType.Switch,isOn:this.continueEntry}).id('entry-continue').accessibilityText('保存后接着记')
                .selectedColor($r('app.color.brand')).onChange((v:boolean)=>{
                  this.continueEntry=v;if(!v){this.keepEntryAccount=false;this.keepEntryCategory=false;}
                })
            }.width('100%')
            if(this.continueEntry){
              Row({space:10}){
                Text('下一笔沿用').fontSize(14).fontColor($r('app.color.soft')).layoutWeight(1)
                Button('账户').ballChoiceStyle(this.keepEntryAccount).onClick(()=>this.keepEntryAccount=!this.keepEntryAccount)
                Button('分类与收支').ballChoiceStyle(this.keepEntryCategory).onClick(()=>this.keepEntryCategory=!this.keepEntryCategory)
              }.width('100%')
              this.hint('仅沿用选中项。金额、商户、备注和支付凭据会清空。')
            }
            Divider().color($r('app.color.divider'))
          }
          Button('根据当前信息重新匹配分类').quietButton().width('100%').height(42)
            .backgroundColor(Color.Transparent).onClick(()=>this.classifyEditor())
          if(this.editorAutomatic&&!this.editID&&!this.repeatSelection){
            Text('请在应用内核对这笔账单。系统实况窗仅显示获准的持续任务进度。')
              .fontSize(13).lineHeight(20).fontColor($r('app.color.soft')).width('100%')
          }
          if(this.lastImage&&this.cloudURL.trim()&&this.cloudModel.trim()){
            Button('这张图片改用云端识别').quietButton().width('100%').enabled(!this.busy).onClick(()=>this.cloudRetry())
          }
        }.glassPanel().padding(16).alignItems(HorizontalAlign.Start)
      }
    }.width('100%')
    if(this.editID){
      this.voucherPanel()
      Button('删除账单').quietButton().backgroundColor(Color.Transparent).fontColor($r('app.color.expense'))
        .width('100%').margin({top:12}).enabled(!this.busy).onClick(()=>this.remove())
    }
  }
  @State categoryQuery:string='';
  @State categoryNewIcon:string='';
  @State categoryCreating:boolean=false;
  @State categoryCreateParent:string='';
  resetCategoryBrowser(direction:string):void {
    this.categoryParent='';this.entryDirection=direction;this.categoryQuery='';
    this.categoryCreating=false;this.newCategory='';this.categoryNewIcon='';
  }
  private categoryResult():LedgerRecord[]{
    return browseCategories(this.displayLedger,this.ledgerID,this.entryDirection,this.categoryParent,this.categoryQuery);
  }
  private commonCategories():LedgerRecord[]{
    return frequentCategories(this.displayLedger,this.ledgerID,this.entryDirection);
  }
  private categoryCount(id:string):number{
    return this.displayLedger.active('category').filter((r:LedgerRecord)=>str(r,'ledger_id')===this.ledgerID&&str(r,'kind')===this.entryDirection&&str(r,'parent_id')===id).length;
  }
  private activeCategory():string{
    if(this.categoryOrigin==='批量整理')return this.bulkCategoryID;
    if(this.categoryOrigin==='预算')return this.budgetCategoryID;
    if(this.categoryOrigin==='分类规则')return this.ruleCategoryID;
    if(this.categoryOrigin==='导入行修正')return this.repairCategory;
    if(this.categoryOrigin==='分类映射')return '';
    return this.categoryID;
  }
  private highlightCategory(row:LedgerRecord):boolean {
    const id=this.activeCategory();
    const chosen=this.displayLedger.find('category',id);
    return row.entity_id===id||!!(chosen&&!chosen.deleted&&str(chosen,'parent_id')===row.entity_id&&!this.categoryQuery.trim());
  }
  private startCategoryEdit(cat:LedgerRecord):void{
    this.categoryEditID=cat.entity_id;this.categoryEditName=str(cat,'name');
    const icon=str(cat,'icon');
    this.categoryEditIcon=icon==='tag'?'':icon;
    this.navigate('编辑分类');
  }
  private drillCategory(id:string):void{
    this.getUIContext().getFocusController().clearFocus();
    this.getUIContext().animateTo({duration:this.reduceMotion?0:180,curve:Curve.EaseOut},()=>{
      this.resetCategoryBrowser(this.entryDirection);this.categoryParent=id;
    });
  }
  private pickCategoryRow(cat:LedgerRecord,manage:boolean,quick:boolean):void{
    if(this.busy)return;
    if(!manage&&(quick||this.categoryQuery.trim()||this.categoryParent)){this.selectCategory(cat.entity_id);return;}
    if(manage&&(this.categoryParent&&!this.categoryQuery.trim()||!!str(cat,'parent_id'))){this.startCategoryEdit(cat);return;}
    this.drillCategory(cat.entity_id);
  }
  @Builder categoryGrid(manage:boolean,quick:boolean) {
    GridRow({columns:{xs:3,sm:4,md:5,lg:6},gutter:{x:6,y:12}}){
      ForEach(quick?this.commonCategories():this.categoryResult(),(cat:LedgerRecord)=>{
        GridCol(){
          Column({space:7}){
            this.categoryArt(this.displayLedger.categoryPath(cat),40,str(cat,'icon')||'tag')
            Text(str(cat,'name')).fontSize(14).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).textAlign(TextAlign.Center).maxLines(2).textOverflow({overflow:TextOverflow.Ellipsis})
            if((this.categoryQuery.trim()||quick)&&str(cat,'parent_id')){
              Text(this.displayLedger.name('category',str(cat,'parent_id'))).fontSize(11).fontColor($r('app.color.faint')).maxLines(1).textOverflow({overflow:TextOverflow.Ellipsis})
            }else if(!quick&&!this.categoryParent&&this.categoryCount(cat.entity_id)>0){
              Text(this.categoryCount(cat.entity_id)+' 个子类').fontSize(11).fontColor($r('app.color.faint'))
            }else if(manage){
              Text(str(cat,'parent_id')?'编辑':'管理').fontSize(11).fontColor($r('app.color.faint'))
            }
          }.width('100%').padding({top:10,bottom:10,left:2,right:2}).borderRadius(16)
          .backgroundColor(!manage&&this.highlightCategory(cat)?$r('app.color.brand_soft'):Color.Transparent)
          .id((quick?'category-recent-':'category-row-')+cat.entity_id)
          .onClick(()=>this.pickCategoryRow(cat,manage,quick))
        }
      },(cat:LedgerRecord)=>cat.entity_id+'-'+this.displayLedger.state.clock+'-'+String(quick)+'-'+String(!!this.categoryQuery.trim()))
    }.width('100%')
  }
  private categoryParents():LedgerRecord[]{
    return browseCategories(this.displayLedger,this.ledgerID,this.entryDirection,'','').filter((r:LedgerRecord)=>!str(r,'parent_id'));
  }
  private categoryParentChoices():SelectOption[]{
    const out:SelectOption[]=[{value:'新建大分类'}];
    return out.concat(this.categoryParents().map((r:LedgerRecord):SelectOption=>({value:str(r,'name')})));
  }
  @Builder categoryCreator(manage:boolean){
    if(this.categoryCreating){
      Column({space:14}){
        Row({space:12}){
          Text('所属大类').fontSize(14).fontColor($r('app.color.soft'))
          Select(this.categoryParentChoices()).optionField().layoutWeight(1)
            .value(this.categoryCreateParent?this.displayLedger.name('category',this.categoryCreateParent):'新建大分类')
            .onSelect((i:number)=>{const parent=this.categoryParents()[i-1];this.categoryCreateParent=parent?parent.entity_id:'';})
        }.width('100%')
        Row({space:12}){
          ForEach([this.newCategory+'|'+this.categoryNewIcon],(stamp:string)=>{
            this.categoryArt(this.newCategory,40,this.categoryNewIcon||'tag')
          },(stamp:string)=>stamp)
          TextInput({text:this.newCategory,placeholder:this.categoryCreateParent?'新建小分类':'新建大分类'}).layoutWeight(1).height(48).borderRadius(14).backgroundColor($r('app.color.field')).maxLength(32).onChange((v:string)=>this.newCategory=v)
        }.width('100%')
        this.categorySymbols(false)
        Row({space:12}){
          Button('取消').quietButton().layoutWeight(1).onClick(()=>{this.categoryCreating=false;this.newCategory='';this.categoryNewIcon='';})
          Button(manage?'保存分类':'建并选中').actionButton().layoutWeight(2).enabled(!this.busy&&this.newCategory.trim().length>0).onClick(()=>this.addCategory())
        }.width('100%')
      }.width('100%')
    }else{
      Button(manage?'添加分类':this.categoryParent?'新建小分类':'新建大分类').quietButton().width('100%').onClick(()=>{
        this.newCategory=this.categoryQuery.trim().slice(0,32);this.categoryQuery='';this.categoryCreateParent=this.categoryParent;this.categoryCreating=true;
      })
    }
  }
  @Builder categories(manage:boolean) {
    this.header(manage?'分类管理':'选择分类',true)
    if(manage){
      Row({space:6}){
        Button('支出').ballChoiceStyle(this.entryDirection==='EXPENSE').onClick(()=>this.resetCategoryBrowser('EXPENSE'))
        Button('收入').ballChoiceStyle(this.entryDirection==='INCOME').onClick(()=>this.resetCategoryBrowser('INCOME'))
      }.width('100%').margin({bottom:14})
    }
    if(!this.categoryCreating){
      Search({value:this.categoryQuery,placeholder:'搜索分类'}).width('100%').height(46).borderRadius(16).backgroundColor($r('app.color.surface')).margin({bottom:14}).onChange((v:string)=>this.categoryQuery=v)
    }
    if(!manage&&!this.categoryParent&&!this.categoryQuery.trim()&&!this.categoryCreating&&this.commonCategories().length>0){
      Column({space:10}){
        Text('最近常用').fontSize(16).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
        this.categoryGrid(false,true)
      }.glassPanel().alignItems(HorizontalAlign.Start).margin({bottom:14})
    }
    Column({space:14}){
      if(this.categoryCreating){
        Text('新建分类').fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
      }else if(this.categoryParent&&!this.categoryQuery.trim()){
        Row({space:10}){
          Button('‹ 返回大分类').quietButton().height(38).fontSize(13).onClick(()=>this.drillCategory(''))
          Text(this.displayLedger.name('category',this.categoryParent)).fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1).maxLines(2)
          if(manage){Button('编辑').quietButton().height(38).fontSize(14).onClick(()=>{
            const r=this.displayLedger.find('category',this.categoryParent);if(r&&!r.deleted)this.startCategoryEdit(r);
          })}
        }.width('100%')
      }else{
        Row({space:12}){
          Text(this.categoryQuery.trim()?'搜索结果':this.entryDirection==='INCOME'?'收入分类':'支出分类').fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
          Blank()
          if(!manage&&this.categoryOrigin!=='预算'&&!this.categoryQuery.trim()&&!this.categoryCreating){Button('选择未分类').quietButton().height(38).fontSize(13).onClick(()=>this.selectCategory(''))}
        }.width('100%')
      }
      if(!this.categoryCreating){
        if(!manage&&this.categoryParent&&!this.categoryQuery.trim()){Button('选择此大分类').quietButton().width('100%').onClick(()=>this.selectCategory(this.categoryParent))}
        if(this.categoryResult().length){this.categoryGrid(manage,false)}
        else{this.hint(this.categoryQuery.trim()?'没有找到这个分类':this.categoryParent?'还没有小分类':'还没有分类')}
      }
      this.categoryCreator(manage)
    }.glassPanel().alignItems(HorizontalAlign.Start)
  }
  async run(action:()=>Promise<void>,updateReminders:boolean=true):Promise<void> {
    if(this.privacyBlocked||this.busy||this.transitioning||!this.loaded)return;this.busy=true;
    try{await action();this.refresh();if(updateReminders&&this.page==='周期提醒'&&this.backgroundReminders)await this.scheduleReminders();}catch(e){if(!this.privacyEnabled&&this.context().applicationInfo.debug&&this.storageName.startsWith('test-'))console.info('GU_TEST_UI_OPERATION_FAILED '+(e as Error).message);this.toast((e as Error).message||'操作未完成，原数据已保留');}finally{this.busy=false;this.maybeAutoReview().catch(()=>{});}
  }
  extraBack():boolean {
    if(this.page==='截屏与实况窗'){this.navigate('快捷记账',true);return true;}
    if(this.page==='编辑分类'){this.navigate('分类管理',true);return true;}
    if(this.page==='编辑账户'){this.navigate(this.accountEditorOrigin,true);return true;}
    if(this.page==='逆回购截图核对'){this.navigate('逆回购',true);return true;}
    if(['手动报价','投资记录','持仓截图核对','持仓冲突核对','分红登记','逆回购'].includes(this.page)){this.navigate('投资持仓',true);return true;}
    if(this.page==='导入行修正'||this.page==='分类映射'||this.page==='导入列匹配'){this.navigate('核对导入',true);return true;}
    if(this.page==='核对导入'){this.navigate('智能导入',true);return true;}
    if(this.page==='存钱计划'){
      if(this.savingID){this.clearSaving();return true;}
      this.clearSaving();this.savingScope='';this.savingGoals=[];this.navigate('设置',true);return true;
    }
    if(this.page==='分期与报销'){
      if(this.trackerMode){this.resetTracker();return true;}
      this.resetTracker();this.trackingScope='';this.trackingPlans=[];this.navigate('设置',true);return true;
    }
    if(this.page==='高级统计'){this.navigate(this.topReturn==='设置'?'设置':'统计',true);return true;}
    if(['导入历史','批量整理','账本管理','智能导入','预算','周期提醒'].includes(this.page)){this.navigate(this.topReturn,true);return true;}
    if(this.page==='编辑分红'){this.navigate('分红登记',true);return true;}if(this.page==='编辑逆回购'){this.navigate(this.repoImporting?'逆回购截图核对':'逆回购',true);return true;}
    if(this.fromAssets&&['账户转账','投资持仓'].includes(this.page)){this.navigate('资产',true);return true;}
    if(this.page==='快捷记账'){this.navigate(this.topReturn,true);return true;}
    if(['资产','账户转账','投资持仓','归账 Pro','隐私与数据','大模型识别','诊断与反馈','分类规则'].includes(this.page)){this.navigate('设置',true);return true;}
    return false;
  }
  availableAccounts():LedgerRecord[]{return this.displayLedger.active('account').filter((a:LedgerRecord)=>accountAvailable(a,this.ledgerID));}
  selectCategory(id:string):void {
    if(this.categoryOrigin==='批量整理')this.bulkCategoryID=id;
    else if(this.categoryOrigin==='预算'){this.budgetDraft(this.currentBudgets().find((b:Budget)=>(b.categoryId||'')===id));this.budgetCategoryID=id;}
    else if(this.categoryOrigin==='分类规则')this.ruleCategoryID=id;
    else if(this.categoryOrigin==='导入行修正'){this.repairCategory=id;this.repairCategoryChanged=true;}else if(this.categoryOrigin==='分类映射')this.setImportCategory(id);
    else {this.categoryID=id;this.categoryUserChosen=true;}
    this.navigate(this.categoryOrigin);
  }
  chooseCategory(origin:string,direction:string='EXPENSE'):void{this.categoryOrigin=origin;this.resetCategoryBrowser(direction);this.navigate('分类');}
  beginAccount(a?:LedgerRecord):void {this.accountEditorOrigin=['资产','账户选择','账户管理','投资持仓'].includes(this.page)?this.page:'账户管理';
    this.pendingAccountID=util.generateRandomUUID(true);this.accountScopes=[];try{this.accountScopes=a?JSON.parse(str(a,'ledger_scope_json')||'[]') as string[]:[];if(!Array.isArray(this.accountScopes)||this.accountScopes.some((v:string)=>typeof v!=='string'))throw new Error();}catch{this.toast('账户适用范围无效，请先核对数据');return;}this.accountEditID=a?.entity_id||'';this.accountName=a?str(a,'name'):'';this.accountKind=a?str(a,'kind'):'CASH';this.accountCurrency=a?str(a,'currency'):'CNY';
    this.accountBalance=a&&typeof a.values['balance_as_of']==='number'?moneyText(num(a,'balance_minor')):'';this.accountAt=dateText(a?num(a,'balance_as_of')||Date.now():Date.now());
    this.accountIncluded=a?a.values['include_net_assets']!==false:true;this.accountHidden=a?.values['hidden']===true;this.navigate('编辑账户');
  }
  async commitAccount():Promise<void>{await this.run(async()=>{const d:AccountDraft={id:this.accountEditID||this.pendingAccountID,name:this.accountName,kind:this.accountKind,currency:this.accountCurrency,balance:this.accountBalance,balanceAt:parseDate(this.accountAt),included:this.accountIncluded,hidden:this.accountHidden,ledgerID:this.ledgerID,scopes:this.accountScopes};if(['投资持仓','账户选择'].includes(this.accountEditorOrigin)&&(d.hidden||d.scopes.length>0&&!d.scopes.includes(this.ledgerID)))throw new Error('请选择适用于当前账本的可见账户');await this.store.update((l:Ledger)=>saveAccount(l,d));if(this.accountEditorOrigin==='账户选择')this.accountID=d.id;if(this.accountEditorOrigin==='投资持仓'&&d.kind==='INVESTMENT')this.investmentAccount=d.id;this.navigate(this.accountEditorOrigin==='账户选择'?'记一笔':this.accountEditorOrigin,true);this.toast('账户已保存');});}
  assetValue(a:LedgerRecord):AccountValue {try{return accountValue(this.displayLedger,a);}catch{return {cashMinor:null,holdingsMinor:0,knownHoldingsMinor:0,missingQuotes:1,totalMinor:null,receivableMinor:0,unreconciledDividendMinor:0};}}
  accountSummary(a:LedgerRecord):string {try{const v=accountValue(this.displayLedger,a);if(str(a,'kind')==='INVESTMENT')return (v.totalMinor!==null?'参考总额 ¥'+moneyText(v.totalMinor)+' · ':'')+'持仓 ¥'+moneyText(v.holdingsMinor)+(v.missingQuotes?' · '+v.missingQuotes+' 项缺报价':'')+(v.cashMinor===null?' · 现金待核对':' · 现金 ¥'+moneyText(v.cashMinor))+(v.receivableMinor?' · 应收分红 ¥'+moneyText(v.receivableMinor):'')+(v.unreconciledDividendMinor?' · 分红到账 ¥'+moneyText(v.unreconciledDividendMinor)+'，现金待校准':'');return v.cashMinor===null?'余额未校准':(str(a,'currency')||'CNY')+' '+moneyText(v.cashMinor);}catch{return '持仓数据需核对，请进入投资持仓检查';}}
  netAssetText():string{
    let total=0,known=0;
    try{
      for(const a of this.displayLedger.active('account')){
        if(a.values['include_net_assets']===false||str(a,'currency')!=='CNY'||str(a,'kind')==='VIRTUAL')continue;
        const v=this.assetValue(a).totalMinor;
        if(v!==null){total=safe(total+v);known++;}
      }
      return known?'¥ '+moneyText(total):'—';
    }catch{return '金额需核对';}
  }
  beginTransfer(row?:LedgerRecord):void {if(row&&!this.canEditBill(row)){this.toast('这笔家庭转账仅记录者可以修改');return;}this.pendingTransferID=util.generateRandomUUID(true);this.transferID=row?.entity_id||'';this.transferFrom=row?str(row,'account_id'):this.availableAccounts()[0]?.entity_id||'';this.transferTo=row?str(row,'to_account_id'):'';this.transferAmount=row?moneyText(num(row,'amount_minor')):'';this.transferTime=dateText(row?num(row,'occurred_at'):Date.now());this.transferNote=row?str(row,'note'):'';this.navigate('账户转账');}
  async commitTransfer():Promise<void>{await this.run(async()=>{await this.store.update((l:Ledger)=>transfer(l,this.transferID||this.pendingTransferID,this.transferFrom,this.transferTo,this.transferAmount,parseDate(this.transferTime),this.ledgerID,this.transferNote));this.navigate('账本');this.toast('转账已记录，不计入收支');});}
  async commitBook():Promise<void>{await this.run(async()=>{if(!this.bookEditID)this.pro.require('multiple_books');const id=this.bookEditID||util.generateRandomUUID(true);await this.store.update((l:Ledger)=>{saveBook(l,id,this.bookName);if(!this.bookEditID){const ids:Record<string,string>={};const cats=l.active('category').filter((c:LedgerRecord)=>str(c,'ledger_id')===this.ledgerID);cats.forEach((c:LedgerRecord)=>ids[c.entity_id]=util.generateRandomUUID(true));cats.forEach((c:LedgerRecord)=>l.edit('category',ids[c.entity_id],{ledger_id:id,name:str(c,'name'),kind:str(c,'kind'),parent_id:ids[str(c,'parent_id')]||null,icon:str(c,'icon')&&str(c,'icon')!=='tag'?str(c,'icon'):null,sort_order:num(c,'sort_order')}));}});if(this.ledgerID!==id)await quickCapture.stop();this.ledgerID=id;this.bookName='';this.bookEditID='';this.toast('账本已保存');});}
  async removeMonth():Promise<void>{const choice=await this.protectedDialog({title:'删除 '+this.month+' 的账单？',message:this.activeFamilyID?'仅删除本月由你记录的家庭账单，其他成员的账单保留，可在回收站恢复。':'仅删除当前账本该月账单，可在回收站恢复。',buttons:[{text:'取消',color:'#697382'},{text:'删除',color:'#C9482F'}]});if(choice.index!==1)return;await this.run(async()=>{let n=0;await this.store.update((l:Ledger)=>{n=deleteMonth(l,this.ledgerID,this.month);});this.toast('已移入回收站 '+n+' 笔');});}
  beginTrade(t?:Trade):void {this.pendingTradeID=util.generateRandomUUID(true);this.tradeID=t?.id||'';this.tradeName=t?.name||'';this.tradeCode=t?.instrument_code||'';this.tradeMarket=t?.market||'FUND';this.tradeAction=t?.action||'BUY';this.tradeQuantity=t?.quantity||'';this.tradeCash=t?moneyText(t.cash_minor):'';this.tradeFee=t?moneyText(t.fee_minor):'0';this.tradeTime=dateText(t?.occurred_at||Date.now());if(t)this.investmentAccount=t.account_id;this.navigate('投资记录');}
  cashNumber(text:string):number {return signedMoney(text);}
  async commitTrade():Promise<void>{await this.run(async()=>{const prior=this.currentTrades().find((t:Trade)=>t.id===this.tradeID);const t:Trade={cost_note:prior?.cost_note||'',id:this.tradeID||this.pendingTradeID,account_id:this.investmentAccount,instrument_code:this.tradeCode.trim(),name:this.tradeName.trim(),market:this.tradeMarket,currency:'CNY',action:this.tradeAction,quantity:this.tradeAction==='DIVIDEND'?'0':this.tradeQuantity,cash_minor:this.tradeAction==='SPLIT'?0:this.cashNumber(this.tradeCash),fee_minor:this.cashNumber(this.tradeFee),occurred_at:prior&&dateText(prior.occurred_at)===this.tradeTime?prior.occurred_at:parseDate(this.tradeTime)};
    if(prior?.cost_note&&(prior.cash_minor!==t.cash_minor||Number(prior.quantity)!==Number(t.quantity)||t.instrument_code!==prior.instrument_code||prior.market!==t.market||prior.action!==t.action)){
      t.cost_note=t.action==='OPENING'?'已手动修正期初持仓，总成本 ¥'+moneyText(t.cash_minor)+'，不另扣费用':'';
    }
    await this.store.update((l:Ledger)=>saveTrade(l,t));this.navigate('投资持仓');this.toast('投资记录已保存');});}
  currentTrades():Trade[]{if(!this.investmentAccount)return [];try{return trades(this.displayLedger,this.investmentAccount);}catch{return [];}}
  investmentIssue():string{if(!this.investmentAccount)return '请先创建或选择人民币投资账户';try{positions(trades(this.displayLedger,this.investmentAccount),quotes(this.displayLedger),dividends(this.displayLedger,this.investmentAccount));return '';}catch(e){return (e as Error).message||'投资数据需核对';}}
  currentPositions():Position[]{try{return positions(this.currentTrades(),quotes(this.displayLedger),dividends(this.displayLedger,this.investmentAccount));}catch{return [];}}
  async commitBudget():Promise<void>{
    await this.run(async()=>{
      if(this.budgetMonth!==this.budgetMonthText)throw new Error('请核对月份');
      const item:Budget={id:this.budgetEditID||newBudgetID(this.ledgerID,this.budgetMonth,this.budgetCategoryID,!!this.activeFamilyID),
        ledgerId:this.ledgerID,month:this.budgetMonth,categoryId:this.budgetCategoryID||null,amountMinor:this.cashNumber(this.budgetAmount)};
      const prior=this.priorBudget;
      await this.store.update((l:Ledger)=>applyBudget(l,item,prior));
      this.budgetDraft();this.toast('预算已保存');
    });
  }
  async commitRecurring():Promise<void>{
    await this.run(async()=>{
      const prior=this.priorReminder;
      const value:Recurring={id:this.recurringID||util.generateRandomUUID(true),title:this.recurringTitle,
        amountMinor:this.cashNumber(this.recurringAmount),nextDate:this.recurringDate.trim(),
        frequency:this.recurringFrequency,enabled:true,lastNotifiedDate:null,anchorDay:Number(this.recurringDate.slice(8,10))};
      await this.store.update((l:Ledger)=>applyReminder(l,value,prior));
      this.reminderDraft();this.toast('提醒已保存');
    });
  }
  async activate():Promise<void>{await this.run(async()=>{const info=await verifyPro(this.proCode);await this.pro.activate(this.proCode);this.proEnabled=this.pro.enabled;await this.uiPrefs?.put('pro-license',this.proCode.trim());await this.uiPrefs?.flush();this.proHolder=info.holder;this.proCode='';this.toast('永久 Pro 已激活');});}
  @Builder accountPicker(label:string,id:string,change:(v:string)=>void,investment:boolean=false) {
    Column({space:8}){Text(label).fontSize(13).fontColor($r('app.color.soft'));Select(this.availableAccounts().filter((a:LedgerRecord)=>!investment||(str(a,'kind')==='INVESTMENT'&&str(a,'currency')==='CNY')).map((a:LedgerRecord):SelectOption=>({value:str(a,'name')}))).optionField().id('account-picker-'+label).accessibilityText(label).value(this.displayLedger.name('account',id)||'请选择').onSelect((index:number)=>{const a=this.availableAccounts().filter((a:LedgerRecord)=>!investment||(str(a,'kind')==='INVESTMENT'&&str(a,'currency')==='CNY'))[index];if(a)change(a.entity_id);}).width('100%').height(48).backgroundColor($r('app.color.field')).borderRadius(14)}.width('100%').alignItems(HorizontalAlign.Start)
  }
  @Builder bookTools(){
    if(this.currentReminders().some((r:Recurring)=>r.enabled&&r.nextDate<=dateText(Date.now()).slice(0,10))){
      Button('有到期账单待处理 ›').quietButton().width('100%').margin({top:10}).onClick(()=>this.navigate('周期提醒'))
    }
    if(this.overview().count>0){
      Row({space:4}){
        Text(this.overview().count+' 笔').fontSize(14).fontColor($r('app.color.soft')).layoutWeight(1)
        Button('导入').quietButton().height(40).backgroundColor(Color.Transparent).padding({left:10,right:10}).onClick(()=>this.navigate('智能导入'))
        Button('多选').quietButton().height(40).backgroundColor(Color.Transparent).padding({left:10,right:5}).onClick(()=>this.startReview(true))
      }.width('100%').margin({top:6,bottom:-6}).padding({left:5})
    }
  }
  private valuationLedger?:Ledger;
  private valuationClock:number=-1;
  private valuationDay:string='';
  private valuations:Map<string,AccountValue>=new Map<string,AccountValue>();
  accountDisplayValue(a:LedgerRecord):AccountValue {
    const day=chinaDay();
    if(this.valuationLedger!==this.displayLedger||this.valuationClock!==this.displayLedger.state.clock||day!==this.valuationDay){
      this.valuationLedger=this.displayLedger;this.valuationClock=this.displayLedger.state.clock;
      this.valuationDay=day;this.valuations.clear();
    }
    const found=this.valuations.get(a.entity_id);
    if(found)return found;
    const value=this.assetValue(a);this.valuations.set(a.entity_id,value);return value;
  }
  assetRows(group:string):LedgerRecord[]{
    return this.displayLedger.active('account').filter((a:LedgerRecord)=>{
      if(a.values['include_net_assets']===false||str(a,'currency')!=='CNY'||str(a,'kind')==='VIRTUAL')return group==='excluded';
      return group===(this.accountDisplayValue(a).totalMinor===null?'pending':'included');
    });
  }
  accountMetricText(positive:boolean):string{
    let total=0;
    try{
      for(const a of this.assetRows('included')){
        const amount=this.accountDisplayValue(a).totalMinor;
        if(amount!==null&&(positive?amount>0:amount<0))total=safe(total+Math.abs(amount));
      }
      return '¥ '+moneyText(total);
    }catch{return '金额需核对';}
  }
  accountKindName(a:LedgerRecord):string{
    if(['A3','A4','A7'].includes(a.entity_id)&&str(a,'kind')==='NETWORK')return '支付账户';
    return ACCOUNT_KINDS.find((k:AccountKind)=>k.code===str(a,'kind'))?.name||str(a,'kind')||'账户';
  }
  accountGlyph(a:LedgerRecord):string{
    const kind=str(a,'kind');
    return kind==='INVESTMENT'?'chart':kind==='CASH'||kind==='VIRTUAL'?'coins':kind==='DEBIT'?'bank':['CREDIT','STORED'].includes(kind)?'card':kind==='LOAN'?'swap':'wallet';
  }
  accountFigure(a:LedgerRecord):string{
    const v=this.accountDisplayValue(a),currency=str(a,'currency');
    if(v.totalMinor===null)return str(a,'kind')==='INVESTMENT'?'待核对':'未校准';
    if(currency==='POINT')return moneyText(v.totalMinor)+' 积分';
    return (currency==='CNY'?'¥ ':currency==='USD'?'US$ ':currency==='HKD'?'HK$ ':currency+' ')+moneyText(v.totalMinor);
  }
  filteredAccounts(select:boolean):LedgerRecord[]{
    const term=this.accountSearch.trim().toLowerCase();
    return (select?this.availableAccounts():this.displayLedger.active('account')).filter((a:LedgerRecord)=>
      !term||[str(a,'name'),this.accountKindName(a),str(a,'currency')].join(' ').toLowerCase().includes(term));
  }
  @Builder accountRows(scope:string){
    Column(){
      ForEach(scope==='select'||scope==='manage'?this.filteredAccounts(scope==='select'):this.assetRows(scope),(a:LedgerRecord,index:number)=>{
        if(index>0){Divider().color($r('app.color.divider')).margin({left:50})}
        Column({space:8}){
          Row({space:11}){
            Column(){this.uiGlyph(this.accountGlyph(a),21,$r('app.color.brand_deep'))}.width(40).height(40).borderRadius(14).backgroundColor($r('app.color.brand_soft')).justifyContent(FlexAlign.Center)
            Column({space:4}){
              Text(str(a,'name')).fontSize(16).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).maxLines(2).textOverflow({overflow:TextOverflow.Ellipsis})
              Text(this.accountKindName(a)+(a.values['hidden']===true?' · 已隐藏':'')).fontSize(12).fontColor($r('app.color.soft'))
            }.layoutWeight(1).alignItems(HorizontalAlign.Start)
            Text(this.accountFigure(a)).fontSize(16).fontWeight(FontWeight.Medium).fontColor(this.accountDisplayValue(a).totalMinor===null?$r('app.color.soft'):(this.accountDisplayValue(a).totalMinor||0)<0?$r('app.color.expense'):$r('app.color.ink')).constraintSize({maxWidth:'43%'}).textAlign(TextAlign.End).wordBreak(WordBreak.BREAK_ALL)
            this.uiGlyph(scope==='select'&&a.entity_id===this.accountID?'check':'chevron',16,$r('app.color.faint'))
          }.width('100%')
          if(str(a,'kind')==='INVESTMENT'){
            Text(this.accountSummary(a).replace(/^参考总额 [^·]+· /,'')).fontSize(13).lineHeight(20).fontColor($r('app.color.soft')).width('100%').padding(10).borderRadius(12).backgroundColor($r('app.color.field'))
          }
        }.width('100%').padding({top:13,bottom:13}).onClick(()=>{
          if(scope==='select'){this.accountID=a.entity_id;this.navigate('记一笔');}else this.beginAccount(a);
        })
      },(a:LedgerRecord,index:number)=>a.entity_id+'-'+this.displayLedger.state.clock+'-'+index+'-'+this.ledgerID)
    }.glassPanel().padding({left:16,right:16,top:3,bottom:3})
  }
  @Builder accounts(select:boolean) {
    this.header(select?'选择账户':'账户管理',true)
    Row({space:10}){
      Row({space:4}){
        SymbolGlyph($r('sys.symbol.magnifyingglass')).fontSize(18).fontColor([$r('app.color.soft')])
        TextInput({text:this.accountSearch,placeholder:'查找账户'}).height(46).padding({left:6,right:6}).backgroundColor(Color.Transparent).onChange((v:string)=>this.accountSearch=v).layoutWeight(1)
        if(this.accountSearch){Button('清空').quietButton().fontSize(13).height(38).padding({left:6,right:6}).backgroundColor(Color.Transparent).onClick(()=>this.accountSearch='')}
      }.layoutWeight(1).padding({left:14,right:6}).borderRadius(17).backgroundColor($r('app.color.surface'))
      Button('新增账户').actionButton().height(46).fontSize(15).onClick(()=>{this.accountSearch='';this.beginAccount();})
    }.margin({bottom:14})
    if(this.filteredAccounts(select).length){
      this.accountRows(select?'select':'manage')
    }else{
      Column({space:10}){
        this.uiGlyph('wallet',30,$r('app.color.brand'))
        Text(this.accountSearch.trim()?'没有匹配的账户':'暂无可用账户').fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
        Text(this.accountSearch.trim()?'试试账户名称、类型或币种':'从现金、银行卡或支付账户开始').fontSize(13).fontColor($r('app.color.soft'))
      }.glassPanel().padding(28)
    }
    if(!select&&this.availableAccounts().length>1){Button('账户转账').quietButton().width('100%').margin({top:14}).onClick(()=>this.beginTransfer())}
  }
  @Builder accountEditor(){
    this.header(this.accountEditID?'编辑账户':'新增账户',true)
    Column({space:16}){
      this.input({label:'账户名称',value:this.accountName,change:(v:string)=>this.accountName=v})
      Text('账户类型').fontSize(13).fontColor($r('app.color.soft')).width('100%')
      GridRow({columns:{xs:2,sm:2,md:4,lg:4},gutter:8}){ForEach(ACCOUNT_KINDS,(k:AccountKind)=>{GridCol(){Button(k.name).quietButton().padding({left:3,right:3}).fontSize(14).height(42).borderRadius(13).width('100%').backgroundColor(this.accountKind===k.code?$r('app.color.brand_soft'):$r('app.color.field')).fontColor(this.accountKind===k.code?$r('app.color.brand'):$r('app.color.soft')).onClick(()=>{if(this.accountKind==='VIRTUAL'&&k.code!=='VIRTUAL'&&this.accountCurrency==='POINT'){this.accountCurrency='CNY';}this.accountKind=k.code;if(k.code==='VIRTUAL'){this.accountCurrency='POINT';this.accountIncluded=false;}})}},(k:AccountKind)=>k.code)}
      Text('账户币种').fontSize(13).fontColor($r('app.color.soft')).width('100%')
      Select([{value:'CNY'},{value:'USD'},{value:'HKD'},{value:'POINT'}]).optionField().value(this.accountCurrency).onSelect((i:number,v:string)=>this.accountCurrency=v).width('100%')
    }.glassPanel()
    this.section('余额校准')
    Column({space:14}){
      this.input({label:this.accountKind==='INVESTMENT'?'账户现金余额（不含持仓）':'余额（留空表示未校准）',value:this.accountBalance,change:(v:string)=>this.accountBalance=v,controlID:'account-balance'})
      this.input({label:'余额校准时间',value:this.accountAt,change:(v:string)=>this.accountAt=v})
      Text(this.accountKind==='INVESTMENT'?'只填剩余现金，无现金填 0。系统会另行汇总持仓市值。':this.accountKind==='CREDIT'?'欠款填负数，溢缴款填正数。':this.accountKind==='LOAN'?'借出填正数，借入填负数。':'校准时间之后的收支会自动计入余额。').fontSize(13).lineHeight(20).fontColor($r('app.color.soft')).width('100%')
      if(this.accountCurrency==='CNY'&&this.accountKind!=='VIRTUAL'){
        Row(){Text('计入人民币净资产').layoutWeight(1);Toggle({type:ToggleType.Switch,isOn:this.accountIncluded}).onChange((v:boolean)=>this.accountIncluded=v)}
      }else{Text('外币与积分单独显示，不计入人民币净资产。').fontSize(13).fontColor($r('app.color.soft')).width('100%')}
    }.glassPanel()
    this.section('适用账本')
    Column({space:13}){
      Button(this.accountScopes.length?'全部账本':'✓ 全部账本').quietButton().width('100%').onClick(()=>this.accountScopes=[])
      ForEach(this.displayLedger.active('ledger'),(book:LedgerRecord)=>{
        Row({space:8}){
          Text(this.displayLedger.name('ledger',book.entity_id)).fontSize(15).layoutWeight(1)
          Checkbox().select(this.accountScopes.includes(book.entity_id)).onChange((checked:boolean)=>{
            if(checked&&!this.accountScopes.includes(book.entity_id))this.accountScopes=this.accountScopes.concat([book.entity_id]);
            if(!checked)this.accountScopes=this.accountScopes.filter((id:string)=>id!==book.entity_id);
          })
        }.width('100%')
      },(book:LedgerRecord)=>book.entity_id)
      Text('清空勾选即可用于全部账本，已有账单保持不变。').fontSize(13).fontColor($r('app.color.soft')).width('100%')
      Divider().color($r('app.color.divider'))
      Row(){Text('隐藏账户').layoutWeight(1);Toggle({type:ToggleType.Switch,isOn:this.accountHidden}).onChange((v:boolean)=>this.accountHidden=v)}
    }.glassPanel()
    Button('保存账户').actionButton().width('100%').margin({top:16}).enabled(!this.busy).onClick(()=>this.commitAccount())
  }
  @Builder assetGroup(group:string,title:string){
    if(this.assetRows(group).length){
      Row(){
        Text(title).fontSize(16).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1)
        Text(this.assetRows(group).length+' 个账户').fontSize(12).fontColor($r('app.color.faint'))
      }.width('100%').padding({left:3,right:3,top:20,bottom:10})
      this.accountRows(group)
    }
  }
  @Builder assetMetric(label:string,tint:ResourceColor){
    Column({space:6}){
      Text(label).fontSize(13).fontColor($r('app.color.soft'))
      Text(this.accountMetricText(label==='资产')).fontSize(18).fontWeight(FontWeight.Medium).fontColor(tint).wordBreak(WordBreak.BREAK_ALL)
    }.layoutWeight(1).alignItems(HorizontalAlign.Start)
  }
  @Builder assets(){
    this.header('资产与余额',true)
    Column({space:12}){
      Row(){
        Text('已估值净资产').fontSize(14).fontColor($r('app.color.soft')).layoutWeight(1)
        Button('新增账户').quietButton().height(34).fontSize(13).onClick(()=>this.beginAccount())
      }.width('100%')
      Text(this.netAssetText()).fontSize(36).fontWeight(FontWeight.Bold).fontColor($r('app.color.ink')).maxFontSize(36).minFontSize(16).maxLines(1).width('100%')
      if(this.assetRows('included').length){
        Row({space:14}){
          this.assetMetric('资产',$r('app.color.income'))
          Column().width(1).height(32).backgroundColor($r('app.color.divider'))
          this.assetMetric('负债',$r('app.color.expense'))
        }.width('100%')
        Text('已计入 '+this.assetRows('included').length+' 个人民币账户'+(this.assetRows('pending').length?' · '+this.assetRows('pending').length+' 个待确认':'')).fontSize(13).fontColor($r('app.color.soft'))
      }else if(this.assetRows('pending').length){
        Text('余额或持仓报价待核对，暂不计入净资产。').fontSize(13).fontColor($r('app.color.soft'))
        if(this.assetRows('pending').some((a:LedgerRecord)=>typeof a.values['balance_as_of']!=='number')){
          Button('设置首个期初余额').actionButton().width('100%').onClick(()=>this.beginAccount(this.assetRows('pending').find((a:LedgerRecord)=>typeof a.values['balance_as_of']!=='number')))
        }
      }else{Text(this.assetRows('excluded').length?'外币、积分和排除的账户单独展示。':'添加账户、校准余额后即可查看净资产。').fontSize(13).fontColor($r('app.color.soft'))}
    }.glassPanel().alignItems(HorizontalAlign.Start)
    Row({space:10}){
      Button('账户转账').quietButton().layoutWeight(1).onClick(()=>this.beginTransfer())
      Button('投资持仓').actionButton().layoutWeight(1).onClick(()=>this.navigate('投资持仓'))
    }.width('100%').margin({top:14})
    this.assetGroup('included','已计入净资产')
    this.assetGroup('pending','待确认余额')
    this.assetGroup('excluded','不计入人民币净资产')
  }
  @Builder transferEditor(){
    this.header('账户转账',true)
    Column({space:16}){this.accountPicker('转出账户',this.transferFrom,(v:string)=>this.transferFrom=v);this.accountPicker('转入账户',this.transferTo,(v:string)=>this.transferTo=v);this.input({label:'转账金额',value:this.transferAmount,change:(v:string)=>this.transferAmount=v});this.input({label:'交易时间',value:this.transferTime,change:(v:string)=>this.transferTime=v});this.input({label:'备注',value:this.transferNote,change:(v:string)=>this.transferNote=v});this.hint('账户之间划转不计入收入、支出和预算。')}.glassPanel()
    Button('保存转账').actionButton().width('100%').margin({top:16}).enabled(!this.busy).onClick(()=>this.commitTransfer())
  }
  @Builder books(){
    this.header('账本管理',true)
    Column(){
      ForEach(this.displayLedger.active('ledger'),(b:LedgerRecord,index:number)=>{
        if(index){Divider().color($r('app.color.divider'))}
        Row({space:12}){
          Row({space:12}){
            Column(){this.uiGlyph('book',21,$r('app.color.brand'))}
              .justifyContent(FlexAlign.Center).width(40).height(40).borderRadius(13).backgroundColor($r('app.color.brand_soft'))
            Column({space:4}){
              Text(this.displayLedger.name('ledger',b.entity_id)).fontSize(17).fontColor($r('app.color.ink')).fontWeight(FontWeight.Medium).maxLines(2)
              Text(b.entity_id===this.ledgerID?'正在使用':'切换账本').fontSize(12).fontColor(b.entity_id===this.ledgerID?$r('app.color.brand'):$r('app.color.soft'))
            }.alignItems(HorizontalAlign.Start).layoutWeight(1)
          }.layoutWeight(1).height(70).onClick(()=>{if(this.busy||this.transitioning||this.privacyBlocked)return;if(this.ledgerID!==b.entity_id)quickCapture.stop().catch(()=>{});this.ledgerID=b.entity_id;this.resetReview();this.budgetDraft();this.reminderDraft();this.ruleDraft();this.billLimit=100;this.navigate('账本');})
          Button('重命名').quietButton().height(40).fontSize(14).onClick(()=>{this.bookEditID=b.entity_id;this.bookName=this.displayLedger.name('ledger',b.entity_id);})
        }.width('100%')
      },(b:LedgerRecord)=>b.entity_id+'-'+this.displayLedger.state.clock+'-'+this.ledgerID)
    }.glassPanel().padding({left:16,right:16,top:4,bottom:4})
    Column({space:14}){
      this.input({label:this.bookEditID?'账本新名称':'新账本名称',value:this.bookName,change:(v:string)=>this.bookName=v})
      Row({space:12}){
        if(this.bookEditID){Button('取消').quietButton().onClick(()=>{this.bookEditID='';this.bookName='';})}
        Button(this.bookEditID?'保存名称':'创建账本').actionButton().layoutWeight(1).enabled(!!this.bookName.trim()).onClick(()=>this.commitBook())
      }.width('100%')
    }.glassPanel().margin({top:16})
  }
  async loadQuotePreference(revision:number,refresh:boolean):Promise<void>{
    this.quoteAutomatic=false;
    const enabled=await this.uiPrefs?.get('investment-refresh-'+this.dataNamespace(),false);
    if(revision!==this.quoteRevision)return;
    this.quoteAutomatic=enabled===true;
    if(refresh&&this.quoteAutomatic)setTimeout(()=>{if(revision===this.quoteRevision)this.loadAutomaticQuotes();},500);
  }
  async toggleAutomaticQuotes(enable:boolean):Promise<void>{
    const revision=++this.quoteRevision;
    this.quoteAutomatic=enable;this.quoteMessage='';
    try{
      await this.uiPrefs?.put('investment-refresh-'+this.dataNamespace(),enable);await this.uiPrefs?.flush();
      if(enable&&revision===this.quoteRevision)this.loadAutomaticQuotes();
    }catch{if(revision===this.quoteRevision){this.quoteAutomatic=!enable;this.toast('未能保存行情设置');}}
  }
  async loadAutomaticQuotes():Promise<void>{
    const revision=++this.quoteRevision,account=this.investmentAccount,store=this.store;
    this.quoteMessage='';
    if(!this.quoteAutomatic||this.page!=='投资持仓'||!account||this.busy||!this.captureAppForeground)return;
    try{
      const wanted=this.currentPositions().filter((p:Position)=>p.quantityText!=='0'&&(!p.quote||!freshQuote(p.quote))).map((p:Position)=>p.symbol);
      if(!wanted.length)return;
      this.quoteMessage='正在更新行情…';
      const clock=store.ledger.state.clock;
      const incoming=await new PublicQuoteClient().fetch(wanted);
      if(revision!==this.quoteRevision)return;
      this.quoteMessage='';
      if(this.busy||!this.captureAppForeground||this.page!=='投资持仓'||this.store!==store||account!==this.investmentAccount||store.ledger.state.clock!==clock)return;
      const good=incoming.filter((q:Quote)=>!q.error);
      if(good.length)await store.update((l:Ledger)=>{
        if(revision!==this.quoteRevision||l.state.clock!==clock)throw new Error('已有更新');
        saveQuotes(l,good);
      });
      if(this.store===store)this.refresh();
      if(revision===this.quoteRevision)this.quoteMessage=good.length===wanted.length?'行情已更新':'部分行情未更新，保留原报价';
    }catch{if(revision===this.quoteRevision)this.quoteMessage='未能自动更新，请检查网络或手动刷新';}
  }
  holdingMetricAmount(cost:boolean):number|null{
    const summary=this.sectionSummary();
    return summary?(cost?summary.cost:summary.totalReturn):null;
  }
  @Builder holdingMetric(cost:boolean){
    Column({space:5}){
      Text(cost?'持仓成本':'含分红总收益').fontSize(12).fontColor($r('app.color.soft'))
      Text(this.holdingMetricAmount(cost)===null?'待报价':'¥ '+moneyText(this.holdingMetricAmount(cost)!)).fontWeight(FontWeight.Medium).fontSize(17)
        .fontColor(!cost&&this.holdingMetricAmount(false)?(this.holdingMetricAmount(false)!>0?$r('app.color.income'):$r('app.color.expense')):$r('app.color.ink')).wordBreak(WordBreak.BREAK_ALL)
    }.layoutWeight(1).alignItems(HorizontalAlign.Start)
  }
  @Builder investments(){
    this.header('投资持仓',true)
    if(this.availableAccounts().some((a:LedgerRecord)=>str(a,'kind')==='INVESTMENT'&&str(a,'currency')==='CNY')){
      Row({space:10}){
        Column(){this.accountPicker('投资账户',this.investmentAccount,(v:string)=>{this.investmentAccount=v;this.loadAutomaticQuotes();},true)}.layoutWeight(1)
        Button('新增账户').quietButton().fontSize(14).onClick(()=>{this.beginAccount();this.accountKind='INVESTMENT';})
      }.alignItems(VerticalAlign.Bottom).width('100%')
    }else{
      Column({space:12}){
        Column(){SymbolGlyph($r('sys.symbol.histogram')).fontSize(28).fontColor([$r('app.color.brand')])}
          .width(56).height(56).borderRadius(28).backgroundColor($r('app.color.brand_soft')).justifyContent(FlexAlign.Center)
        Text('添加第一个投资账户').fontSize(18).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
        Text('可导入持仓截图或手动记录交易，本金不计入日常收支。').fontSize(14).lineHeight(21).textAlign(TextAlign.Center).fontColor($r('app.color.soft'))
        Button('创建投资账户').actionButton().width('100%').constraintSize({maxWidth:288}).margin({top:6}).onClick(()=>{this.beginAccount();this.accountKind='INVESTMENT';})
      }.glassPanel()
    }
    if(this.investmentAccount){
      Row({space:3}){
        ForEach(['全部','股票','ETF','场外基金','其他证券'],(name:string)=>{
          Button(name).quietButton().padding({left:1,right:1}).fontSize(13).height(40).borderRadius(20)
            .fontColor(this.investmentSectionName===name?$r('app.color.brand_deep'):$r('app.color.soft'))
            .layoutWeight(name.length>3?1.36:1).backgroundColor(this.investmentSectionName===name?$r('app.color.surface'):Color.Transparent)
            .onClick(()=>this.investmentSectionName=name)
        },(name:string)=>name)
      }.width('100%').padding(4).borderRadius(24).backgroundColor($r('app.color.field')).margin({top:14})
      Column({space:13}){
        if(this.investmentIssue()){this.hint(this.investmentIssue())}
        else if(this.visiblePositions().length){
          if(this.sectionSummary()){
            Row(){
              Text(this.investmentSectionName+'汇总 · '+this.sectionSummary()!.count+' 项持仓').fontSize(14).fontColor($r('app.color.soft')).layoutWeight(1)
              this.uiGlyph('chart',20,$r('app.color.brand_deep'))
            }.width('100%')
            Text(this.sectionSummary()!.value===null?'参考市值待更新':'参考市值 ¥'+moneyText(this.sectionSummary()!.value!)).fontSize(24).fontWeight(FontWeight.Bold).fontColor($r('app.color.ink')).maxFontSize(24).minFontSize(14).maxLines(1).width('100%')
            Row({space:12}){
              this.holdingMetric(true)
              this.holdingMetric(false)
            }.width('100%')
            if(this.sectionSummary()!.missing){this.hint(this.sectionSummary()!.missing+' 项缺报价，暂不合计市值和盈亏。')}
            if(this.sectionSummary()!.pending){this.hint('部分报价早于除息日，等待新报价后再合计收益。')}
          }else{this.hint('金额超过可汇总范围，请逐笔核对。')}
        }else{
          Text(this.investmentSectionName==='全部'?'还没有持仓':'此分组暂无持仓').fontSize(18).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
          Text(this.investmentSectionName==='全部'?'可选择多张持仓截图，核对后保存。':'可以切换分组，或添加一笔交易。').fontSize(13).fontColor($r('app.color.soft'))
        }
        Row({space:10}){
          Button('新增记录').actionButton().layoutWeight(1).onClick(()=>this.beginTrade())
          Button('持仓截图').quietButton().layoutWeight(1).onClick(()=>this.holdingScreenshot(false))
        }.width('100%')
        Row({space:6}){
          Button('分红登记').quietButton().backgroundColor(Color.Transparent).height(40).fontSize(14).padding({left:2,right:2}).layoutWeight(1).onClick(()=>this.navigate('分红登记'))
          Button('逆回购').quietButton().backgroundColor(Color.Transparent).height(40).fontSize(14).padding({left:2,right:2}).layoutWeight(1).onClick(()=>this.navigate('逆回购'))
          Button('刷新每日行情').quietButton().backgroundColor(Color.Transparent).height(40).fontSize(14).padding({left:2,right:2}).layoutWeight(1.35).enabled(!this.busy).onClick(()=>this.refreshQuotes())
        }.width('100%')
        if(this.quoteMessage){Text(this.quoteMessage).fontSize(13).fontColor($r('app.color.soft'))}
      }.glassPanel().alignItems(HorizontalAlign.Start).margin({top:14})
      ForEach(this.visiblePositions(),(p:Position)=>{
        Column({space:11}){
          Row({space:10}){
            Text(p.name).fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1)
            Text(p.symbol).fontSize(12).fontColor($r('app.color.faint'))
          }.width('100%')
          Text('份额 '+p.quantityText+' · 成本 ¥'+moneyText(p.costMinor)).fontSize(14).fontColor($r('app.color.soft'))
          if(p.quantityText!=='0'){
            Text('平均持仓成本 ¥'+averageHoldingCost(p.costMinor,p.quantityText)+(p.quote?.price?' · 最新参考价 ¥'+p.quote.price:'')).fontSize(14).fontColor($r('app.color.soft'))
            Text(p.valueMinor===null?'暂无报价':'市值 ¥'+moneyText(p.valueMinor)+' · 持有收益 ¥'+moneyText(p.unrealizedMinor||0)).fontSize(15).fontColor($r('app.color.ink'))
            Text((p.quote?.date||'')+' '+(p.quote?.source||'请刷新行情')).fontSize(12).fontColor($r('app.color.soft'))
            if(p.quote?.error){this.hint(p.quote.error)}
          }else{this.hint('已清仓，保留历史收益')}
          Divider().color($r('app.color.divider'))
          Text(p.totalReturnMinor===null?'总收益待报价核对':'含分红总收益 ¥'+moneyText(p.totalReturnMinor)).fontSize(16).fontWeight(FontWeight.Medium)
             .fontColor((p.totalReturnMinor||0)>0?$r('app.color.income'):(p.totalReturnMinor||0)<0?$r('app.color.expense'):$r('app.color.ink'))
          if(p.dividendQuotePending){this.hint('报价早于除息日，更新后再合计收益。')}
          Text('已实现收益 ¥'+moneyText(p.realizedMinor)+'（含已到账分红）').fontSize(13).fontColor($r('app.color.soft'))
          Text('应收分红 ¥'+moneyText(p.receivableDividendMinor)+' · 已到账分红 ¥'+moneyText(p.paidDividendMinor)).fontSize(13).fontColor($r('app.color.soft'))
          Row({space:8}){
            Button('登记分红').quietButton().layoutWeight(1).onClick(()=>this.beginDividend(undefined,p))
            if(p.quantityText!=='0'){Button('手动报价').quietButton().layoutWeight(1).onClick(()=>this.beginQuote(p))}
          }.width('100%')
        }.glassPanel().margin({top:14}).alignItems(HorizontalAlign.Start)
      },(p:Position)=>this.investmentAccount+'|'+p.symbol+'-'+this.displayLedger.state.clock)
      if(this.currentTrades().some((t:Trade)=>this.visibleSymbol(t.market+':'+t.instrument_code))){
        this.section('交易记录','仅显示当前分组，买卖本金不计入日常收支。')
        Column(){ForEach(this.currentTrades().filter((t:Trade)=>this.visibleSymbol(t.market+':'+t.instrument_code)).sort((a:Trade,b:Trade)=>b.occurred_at-a.occurred_at),(t:Trade)=>{
          this.settingsRow(t.name+' · '+this.actionLabel(t.action),dateText(t.occurred_at)+' · '+t.quantity+' 份 · ¥'+moneyText(t.cash_minor)+(t.fee_minor?' · 手续费 ¥'+moneyText(t.fee_minor):'')+(t.cost_note?' · '+t.cost_note:''),'↗',()=>this.beginTrade(t))
          Divider().color($r('app.color.divider'))
        },(t:Trade)=>this.investmentAccount+'-'+t.id+'-'+this.displayLedger.state.clock)}.glassPanel().padding({left:16,right:16,top:4,bottom:4})
      }
      Column({space:9}){
        Row(){Text('进入时更新行情').fontSize(16).fontColor($r('app.color.ink')).layoutWeight(1);Toggle({type:ToggleType.Switch,isOn:this.quoteAutomatic}).onChange((v:boolean)=>this.toggleAutomaticQuotes(v))}
        Text('开启后仅发送公开证券代码，15 分钟内复用报价。新行情可能替换手动报价。').fontSize(13).lineHeight(20).fontColor($r('app.color.soft'))
        Text('手机直连公开行情，NAS 可选。此处按行情日期估值，不会向券商下单。').fontSize(13).lineHeight(20).fontColor($r('app.color.soft'))
      }.glassPanel().margin({top:14}).alignItems(HorizontalAlign.Start)
    }
  }
  visibleSymbol(symbol:string):boolean{return this.investmentSectionName==='全部'||investmentSection(symbol)===this.investmentSectionName;}
  visiblePositions():Position[]{return this.currentPositions().filter((p:Position)=>this.visibleSymbol(p.symbol));}
  private summaryKey:string='';
  private summarySource?:Ledger;
  private summaryData?:InvestmentSummary;
  sectionSummary():InvestmentSummary|undefined{
    const key=JSON.stringify([this.displayLedger.state.clock,this.investmentAccount,this.investmentSectionName,chinaDay()]);
    if(this.summaryKey!==key||this.summarySource!==this.displayLedger){
      this.summaryKey=key;this.summarySource=this.displayLedger;
      try{this.summaryData=summarizePositions(this.visiblePositions());}catch{this.summaryData=undefined;}
    }
    return this.summaryData;
  }
  beginQuote(p:Position):void{
    this.manualSymbol=p.symbol;this.manualPrice=p.quote?.price||'';this.manualDate=p.quote?.date||chinaDay();
    this.navigate('手动报价');
  }
  async commitQuote():Promise<void>{
    await this.run(async()=>{
      await this.store.update((l:Ledger)=>saveManualQuote(l,this.investmentAccount,this.manualSymbol,this.manualPrice,this.manualDate));
      this.navigate('投资持仓',true);this.toast('报价已核对');
    });
  }
  @Builder quoteEditor(){
    this.header('手动报价',true)
    Column({space:14}){
      Text(this.manualSymbol).fontSize(17).fontWeight(FontWeight.Medium)
      this.input({label:'单位净值 / 收盘价（元）',value:this.manualPrice,change:(v:string)=>this.manualPrice=v})
      this.input({label:'行情日期 YYYY-MM-DD',value:this.manualDate,change:(v:string)=>this.manualDate=v})
      this.hint('当前空间同代码持仓共用该报价，保存后重新估算市值与收益。不会新增交易或改动现金。刷新行情可能替换手动报价。')
      Button('保存报价').actionButton().width('100%').enabled(!this.busy).onClick(()=>this.commitQuote())
    }.glassPanel()
  }
  tradeActions():string[]{return this.tradeID&&this.tradeAction==='DIVIDEND'?['BUY','SELL','OPENING','DIVIDEND','SPLIT']:['BUY','SELL','OPENING','SPLIT'];}
  actionLabel(action:string):string {const codes=['BUY','SELL','OPENING','DIVIDEND','SPLIT'];return ['买入','卖出','期初持仓','现金分红','份额拆分'][codes.indexOf(action)]||action;}
  @Builder tradeEditor(){
    this.header(this.tradeID?'编辑投资记录':'新增投资记录',true)
    Column({space:16}){
      this.accountPicker('投资账户',this.investmentAccount,(v:string)=>this.investmentAccount=v,true)
      Select([{value:'基金'},{value:'沪市股票'},{value:'深市股票'}]).optionField().value(this.tradeMarket==='FUND'?'基金':this.tradeMarket==='SH'?'沪市股票':'深市股票').onSelect((i:number)=>this.tradeMarket=['FUND','SH','SZ'][i]).width('100%')
      this.input({label:'六位代码',value:this.tradeCode,change:(v:string)=>this.tradeCode=v})
      this.input({label:'名称',value:this.tradeName,change:(v:string)=>this.tradeName=v})
      Select(this.tradeActions().map((v:string):SelectOption=>({value:this.actionLabel(v)}))).optionField().id('trade-action').value(this.actionLabel(this.tradeAction)).onSelect((i:number)=>this.tradeAction=this.tradeActions()[i]).width('100%')
      this.input({label:this.tradeAction==='SPLIT'?'拆分新增份额':'份额 / 股数',value:this.tradeQuantity,change:(v:string)=>this.tradeQuantity=v,controlID:'trade-quantity'})
      this.input({label:this.tradeAction==='OPENING'?'已核对的持仓成本':this.tradeAction==='SPLIT'?'拆分金额为 0':'成交金额（元）',value:this.tradeAction==='SPLIT'?'0':this.tradeCash,change:(v:string)=>this.tradeCash=v,controlID:'trade-cash'})
      this.input({label:'费用（元）',value:this.tradeFee,change:(v:string)=>this.tradeFee=v})
      this.input({label:'交易时间',value:this.tradeTime,change:(v:string)=>this.tradeTime=v})
      this.hint('期初持仓填写当前份额及其成本。没有实际份额时，请查看持仓详情后补充，不用金额代替份额。')
    }.glassPanel()
    Button('保存投资记录').actionButton().width('100%').margin({top:16}).enabled(!this.busy).onClick(()=>this.commitTrade())
    if(this.tradeID){Button('删除投资记录').quietButton().fontColor($r('app.color.expense')).width('100%').margin({top:12}).onClick(()=>this.deleteTradeConfirm())}
  }
  async deleteTradeConfirm():Promise<void>{const result=await this.protectedDialog({title:'删除这条投资记录？',message:'会重新计算此后的持仓；若造成卖出超过持仓，将阻止删除。',buttons:[{text:'取消',color:'#697382'},{text:'删除',color:'#C9482F'}]});if(result.index===1)await this.run(async()=>{await this.store.update((l:Ledger)=>removeTrade(l,this.tradeID));this.navigate('投资持仓');});}
  private spentSource?:Ledger;
  private spentKey:string='';
  private spentBoard?:BudgetBoard;
  private priorBudget?:Budget;
  @State budgetMonthText:string='';
  budgetSummary(ledger:string,month:string):BudgetBoard{
    const key=JSON.stringify([this.displayLedger.state.clock,ledger,month]);
    if(!this.spentBoard||this.spentSource!==this.displayLedger||this.spentKey!==key){
      this.spentBoard=budgetBoard(this.displayLedger,ledger,month);
      this.spentSource=this.displayLedger;this.spentKey=key;
    }
    return this.spentBoard;
  }
  spent(b:Budget):number{
    const board=this.budgetSummary(b.ledgerId,b.month);
    if(!b.categoryId)return board.total.used;
    return board.lines.find((v:BudgetLine)=>v.budget?.id===b.id)?.used||0;
  }
  budgetTotal():BudgetLine{return this.budgetSummary(this.ledgerID,this.budgetMonth).total;}
  budgetLines():BudgetLine[]{return this.budgetSummary(this.ledgerID,this.budgetMonth).lines;}
  currentBudgets():Budget[]{try{return budgets(this.displayLedger,this.ledgerID,this.budgetMonth);}catch{return [];}}
  currentReminders():Recurring[]{try{return orderedReminders(this.displayLedger);}catch{return [];}}
  scheduleIssue(kind:string):string{
    try{
      if(kind==='预算')this.budgetSummary(this.ledgerID,this.budgetMonth);
      else orderedReminders(this.displayLedger);
      return '';
    }catch{return '有一条'+kind+'记录需要核对，原始数据已保留。可先导出备份与诊断记录。';}
  }
  budgetDraft(b?:Budget):void{
    this.budgetPoint=0;this.priorBudget=b;this.budgetMonthText=this.budgetMonth;
    this.budgetEditID=b?.id||'';this.budgetCategoryID=b?.categoryId||'';
    this.budgetAmount=b?moneyText(b.amountMinor):'';
  }
  openBudgetLine(line:BudgetLine):void{
    this.budgetDraft(line.budget);this.budgetCategoryID=line.category;
  }
  budgetPeriod(n:number):void{
    const d=movePeriod(this.budgetMonth+'-01','月',n);
    if(d<'2000-01-01'||d>'2099-12-31'){this.toast('已到可查看的日期范围');return;}
    this.budgetMonth=d.slice(0,7);this.budgetDraft();
  }
  budgetTypeMonth(v:string):void{
    this.budgetMonthText=v;
    if(/^20\d{2}-(0[1-9]|1[0-2])$/.test(v)&&v!==this.budgetMonth){this.budgetMonth=v;this.budgetDraft();}
  }
  async removeBudget(b:Budget):Promise<void>{
    await this.run(async()=>{
      const store=this.store;
      const result=await this.protectedDialog({title:'移除预算？',
        message:b.month+' · '+(b.categoryId?this.categoryLabel(b.categoryId):'月总预算')+'，账单保持不变。',
        buttons:[{text:'取消',color:'#697382'},{text:'移除',color:'#C9482F'}]});
      if(result.index!==1)return;
      if(this.store!==store||this.ledgerID!==b.ledgerId||this.budgetMonth!==b.month||this.page!=='预算')throw new Error('已切换页面或账本，请重新选择');
      await store.update((l:Ledger)=>{
        if(!budgets(l,b.ledgerId,b.month).some((a:Budget)=>a.id===b.id&&a.amountMinor===b.amountMinor&&a.categoryId===b.categoryId))throw new Error('预算已变化，请重新核对');
        l.edit('budget',b.id,{},true);
      });
      this.budgetDraft();
    });
  }
  budgetRemaining(row:BudgetLine):string{
    if(!row.budget)return '已用 ¥'+moneyText(row.used);
    const left=row.budget.amountMinor-row.used;
    return (left<0?'超出 ¥':'剩余 ¥')+moneyText(Math.abs(left));
  }
  budgetUseText(row:BudgetLine):string{
    if(!row.budget)return '还没设置月总预算';
    return '已用 ¥'+moneyText(row.used)+' / ¥'+moneyText(row.budget.amountMinor)+' · '+(row.used/row.budget.amountMinor*100).toFixed(1)+'%';
  }
  @Builder budgetEditor(){
    Column({space:12}){
      Row({space:8}){
        if(this.budgetCategoryID){this.categoryArt(this.categoryLabel(this.budgetCategoryID),32,this.categoryImageID(this.budgetCategoryID))}
        Text(this.budgetCategoryID?this.categoryLabel(this.budgetCategoryID)+'预算':'设置月总预算').fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1)
        if(this.budgetEditID||this.budgetCategoryID){Button('取消').quietButton().fontSize(13).height(36).onClick(()=>this.budgetDraft())}
      }.width('100%')
      this.input({label:'金额（元）',controlID:'预算金额',value:this.budgetAmount,change:(v:string)=>this.budgetAmount=v})
      Row({space:10}){
        if(this.budgetEditID){Button('移除').quietButton().fontColor($r('app.color.expense')).enabled(!this.busy).onClick(()=>{if(this.priorBudget)this.removeBudget(this.priorBudget);})}
        Button(this.budgetEditID?'更新预算':'保存预算').actionButton().layoutWeight(1).enabled(!this.busy&&!!this.budgetAmount.trim()).onClick(()=>this.commitBudget())
      }.width('100%')
    }.glassPanel().margin({top:14})
  }
  @Builder budgetPage(){
    this.header('预算',true)
    Row({space:10}){
      Button('上月').quietButton().height(40).enabled(!this.busy).onClick(()=>this.budgetPeriod(-1))
      TextInput({text:this.budgetMonthText,placeholder:'YYYY-MM'}).id('月份 YYYY-MM').fontSize(17).fontWeight(FontWeight.Medium)
        .layoutWeight(1).textAlign(TextAlign.Center).height(44).backgroundColor(Color.Transparent).fontColor($r('app.color.ink'))
        .enabled(!this.busy).enterKeyType(EnterKeyType.Done).onSubmit(()=>this.getUIContext().getFocusController().clearFocus())
        .onChange((v:string)=>this.budgetTypeMonth(v))
      Button('下月').quietButton().height(40).enabled(!this.busy).onClick(()=>this.budgetPeriod(1))
    }.width('100%').margin({bottom:14})
    if(this.budgetMonthText!==this.budgetMonth){
      this.hint('请输入有效月份，例如 2027-03')
    }else if(this.scheduleIssue('预算')){this.hint(this.scheduleIssue('预算'))}
    else{
      Column({space:10}){
        Row(){
          Text('月总预算').fontSize(15).fontColor($r('app.color.soft')).layoutWeight(1)
          if(this.budgetTotal().budget&&!this.budgetEditID&&!this.budgetCategoryID){
            Button('修改').quietButton().height(34).fontSize(13).onClick(()=>this.openBudgetLine(this.budgetTotal()))
          }
        }.width('100%')
        Text(this.budgetRemaining(this.budgetTotal())).fontSize(30).fontWeight(FontWeight.Bold).maxFontSize(30).minFontSize(14).maxLines(1).width('100%')
          .fontColor(this.budgetTotal().used>(this.budgetTotal().budget?.amountMinor||Number.MAX_SAFE_INTEGER)?$r('app.color.expense'):$r('app.color.ink'))
        if(this.budgetTotal().budget){
          Progress({value:Math.min(this.budgetTotal().used,this.budgetTotal().budget!.amountMinor),total:this.budgetTotal().budget!.amountMinor,type:ProgressType.Linear})
            .color(this.budgetTotal().used>this.budgetTotal().budget!.amountMinor?$r('app.color.expense'):$r('app.color.brand')).width('100%')
        }
        Text(this.budgetUseText(this.budgetTotal())).fontSize(14).fontColor($r('app.color.soft')).width('100%')
      }.glassPanel().alignItems(HorizontalAlign.Start)
      if(this.budgetEditID||this.budgetCategoryID||!this.budgetTotal().budget){this.budgetEditor()}
      if(!this.budgetEditID&&!this.budgetCategoryID){
        Row(){
          Text('分类预算').fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1)
          Button('选分类').quietButton().height(38).fontSize(14).onClick(()=>this.chooseCategory('预算'))
        }.width('100%').margin({top:18,bottom:10})
        if(this.budgetLines().length){
          Column(){
            ForEach(this.budgetLines(),(line:BudgetLine,index:number)=>{
              if(index>0){Divider().color($r('app.color.divider'))}
              Column({space:8}){
                Row({space:10}){
                  this.categoryArt(this.categoryLabel(line.category),34,this.categoryImageID(line.category))
                  Column({space:4}){
                    Text(line.category?this.categoryLabel(line.category):'另一条月总预算').fontSize(16).fontColor($r('app.color.ink')).fontWeight(FontWeight.Medium)
                    Text(line.budget?this.budgetUseText(line):'已用 ¥'+moneyText(line.used)).fontSize(12).fontColor($r('app.color.soft'))
                  }.layoutWeight(1).alignItems(HorizontalAlign.Start)
                  Text(line.budget?this.budgetRemaining(line):'设额度').fontSize(13).fontColor(line.budget&&line.used>line.budget.amountMinor?$r('app.color.expense'):$r('app.color.brand')).constraintSize({maxWidth:'41%'})
                  this.uiGlyph('chevron',14,$r('app.color.faint'))
                }.width('100%')
                if(line.budget){
                  Progress({value:Math.min(line.used,line.budget.amountMinor),total:line.budget.amountMinor,type:ProgressType.Linear})
                    .color(line.used>line.budget.amountMinor?$r('app.color.expense'):$r('app.color.brand')).width('100%')
                }
              }.width('100%').padding({top:12,bottom:12}).onClick(()=>this.openBudgetLine(line))
            },(line:BudgetLine,index:number)=>JSON.stringify([line.id,index,this.ledgerID,this.budgetMonth,line.used,line.budget?.amountMinor,this.displayLedger.state.clock]))
          }.glassPanel().padding({left:16,right:16,top:4,bottom:4})
        }else{this.hint('选择支出分类设置额度，有消费的分类也会出现在这里。')}
        this.budgetTimeline()
        this.hint('划转和不计预算的账单不占额度。关联退款冲减原分类，大分类包含小分类。各项额度不叠加到月总预算。')
      }
    }
  }
  async loadReminderSetting():Promise<void>{
    this.reminderDraft();this.reminderStatus='';this.reminderTestStatus='';this.calendarStatus='';
    this.backgroundReminders=await this.uiPrefs?.get('background-reminders-'+this.dataNamespace(),false) as boolean||false;
    if(this.backgroundReminders)await this.scheduleReminders();
  }
  private scheduledLabel(count:number):string{
    return count>0?'已预约 '+count+' 项，下次到期日 09:00 提醒。':'暂无未来的到期事项，尚未向系统预约提醒。';
  }
  async scheduleReminders():Promise<void>{
    const space=this.dataNamespace();
    try{
      // A read error must not be treated as an instruction to cancel every reminder.
      const rows=orderedReminders(this.displayLedger);
      const count=await this.reminderScheduler.reconcile(this.context(),space,rows,this.backgroundReminders);
      if(space===this.dataNamespace())this.reminderStatus=this.backgroundReminders?this.scheduledLabel(count):'系统提醒已关闭';
    }catch(e){if(space===this.dataNamespace())this.reminderStatus='提醒更新失败。'+(e as Error).message;}
  }
  async setBackgroundReminders(value:boolean):Promise<void>{
    if(value===this.backgroundReminders)return;
    await this.run(async()=>{
      const before=this.backgroundReminders,space=this.dataNamespace(),prefs=this.uiPrefs;
      let scheduled=false;
      this.backgroundReminders=value;
      try{
        if(!prefs)throw new Error('暂时无法保存提醒设置，请重试');
        const rows=orderedReminders(this.displayLedger);
        if(value)await this.reminderScheduler.authorize(this.context());
        const count=await this.reminderScheduler.reconcile(this.context(),space,rows,value);
        scheduled=true;
        await prefs.put('background-reminders-'+space,value);await prefs.flush();
        this.reminderStatus=value?this.scheduledLabel(count):'系统提醒已关闭，仍可在应用内查看到期事项。';
        this.reminderTestStatus='';
      }catch(e){
        this.backgroundReminders=before;
        this.reminderStatus=(e as Error).message||'系统提醒设置未保存';
        if(scheduled&&prefs){
          try{
            await this.reminderScheduler.reconcile(this.context(),space,orderedReminders(this.displayLedger),before);
            await prefs.put('background-reminders-'+space,before);await prefs.flush();
          }catch{this.reminderStatus='提醒设置未能完全恢复，请重新核对。';}
        }
      }
    },false);
  }
  private isolatedReminderTest():boolean{
    return this.context().applicationInfo.debug&&/^test-[^|]+\|offline$/.test(this.dataNamespace());
  }
  async testReminder(calendar:boolean):Promise<void>{
    if(this.busy||this.transitioning||this.privacyBlocked||!this.loaded)return;
    const space=this.dataNamespace();
    this.busy=true;
    const label=calendar?'日历型':'倒计时';
    try{
      if(calendar)await this.reminderScheduler.probeCalendar(this.context(),space);
      else await this.reminderScheduler.probe(this.context(),space);
      if(space===this.dataNamespace())this.reminderTestStatus=label+'测试已预约，请在 '+(calendar?'30':'15')+' 秒后查看通知中心。';
    }catch(e){if(space===this.dataNamespace())this.reminderTestStatus=label+'测试未预约。'+((e as Error).message||'请检查系统通知设置');}
    finally{this.busy=false;}
  }
  private calendarExportKey(r:Recurring):string{
    return 'calendar-export-'+importHash(JSON.stringify([this.dataNamespace(),r.id]));
  }
  async openCalendar(r?:Recurring):Promise<void>{
    if(this.calendarBusy||this.busy||this.transitioning||this.privacyBlocked||!this.loaded)return;
    if(!r&&!this.isolatedReminderTest())return;
    if(r&&(!r.enabled||this.backgroundReminders))return;
    this.calendarBusy=true;
    this.busy=true;
    const space=this.dataNamespace(),prefs=this.uiPrefs;
    this.calendarStatus='';
    try{
      let at=(Math.floor(Date.now()/60000)+3)*60000;
      if(r){
        const next=reminderPlan(space,[r])[0];
        if(!next)throw new Error('下次提醒时间已过，请先更新日期。');
        at=next.at;
        if(!prefs)throw new Error('无法核对上次添加记录，请重试。');
        const last=await prefs.get(this.calendarExportKey(r),'') as string;
        if(last){
          const reply=await this.protectedDialog({title:'请核对系统日历',message:'此计划已于本机添加过日程（原定 '+last+'）。请先在系统日历中核对，避免重复提醒。',buttons:[{text:'取消',color:'#697382'},{text:'继续添加',color:'#2468D9'}]});
          if(reply.index!==1)return;
        }
      }
      if(space!==this.dataNamespace()||this.page!=='周期提醒'||this.privacyBlocked)return;
      if(r&&!matchesReminder(this.displayLedger.find('recurring',r.id),r))throw new Error('计划已变化，请重新核对日期。');
      const event:calendarManager.Event={type:calendarManager.EventType.NORMAL,title:r?'归账提醒':'归账提醒测试',startTime:at,endTime:at+600000,reminderTime:[0]};
      const id=await calendarManager.getCalendarManager(this.context()).editEvent(event);
      if(space!==this.dataNamespace())return;
      if(id>0){
        this.calendarStatus='已添加到系统日历。请在日历中查看提醒时间、修改或删除日程。';
        if(r&&prefs){
          try{await prefs.put(this.calendarExportKey(r),r.nextDate);await prefs.flush();}
          catch{this.calendarStatus='已添加到日历，本机标记未保存。再次添加前请核对日历。';}
        }
      }else this.calendarStatus=id<0?'已取消，未添加日程。':'未能确认结果，请先在日历中核对。';
    }catch(e){const message=(e as Error).message||'';
      this.calendarStatus=/[一-龥]/.test(message)?message:'系统日历暂时无法确认保存结果，请在日历中核对后再试。';}
    finally{this.busy=false;this.calendarBusy=false;}
  }
  async removePlan(r:Recurring):Promise<void>{
    await this.run(async()=>{
      const store=this.store,book=this.ledgerID;
      const result=await this.protectedDialog({
        title:'移除周期提醒？',message:r.title+' · '+r.nextDate+'\n停止此计划的后续提醒，保留历史账单。同步后其他设备也会移除该计划。',
        buttons:[{text:'取消',color:'#697382'},{text:'确认移除',color:'#C9482F'}]
      });
      if(result.index!==1)return;
      if(this.store!==store||book!==this.ledgerID||this.page!=='周期提醒')throw new Error('已切换页面或账本，请重新选择');
      await store.update((l:Ledger)=>removeRecurring(l,r));
      if(this.recurringID===r.id)this.reminderDraft();
      this.toast('计划已移除，历史账单不变');
    });
  }
  @State reminderEditing:boolean=false;
  private priorReminder?:Recurring;
  reminderDraft(r?:Recurring,create:boolean=false):void{
    this.priorReminder=r;this.recurringID=r?.id||'';this.recurringTitle=r?.title||'';
    this.recurringAmount=r?moneyText(r.amountMinor):'';
    const date=new Date();date.setDate(date.getDate()+1);
    this.recurringDate=r?.nextDate||(create?dateText(date.getTime()).slice(0,10):'');
    this.recurringFrequency=r?.frequency||'MONTHLY';this.reminderEditing=create||!!r;
  }
  planToday():string{return dateText(Date.now()).slice(0,10);}
  planDueCount():number{return this.currentReminders().filter((r:Recurring)=>r.enabled&&r.nextDate<=this.planToday()).length;}
  planStatus(r:Recurring):string{
    if(!r.enabled)return '已完成';
    if(r.nextDate<this.planToday())return '已逾期';
    return r.nextDate===this.planToday()?'今天到期':'待到期';
  }
  async handleReminder(r:Recurring):Promise<void>{
    await this.run(async()=>{
      const store=this.store,book=this.ledgerID;
      if(r.nextDate>this.planToday()){
        const reply=await this.protectedDialog({title:'提前处理提醒？',
          message:r.title+' 将在 '+r.nextDate+' 到期。'+(r.frequency==='ONCE'?'此操作会结束这次提醒。':'此操作会顺延到下一期。')+'不会生成账单。',
          buttons:[{text:'取消',color:'#697382'},{text:'已处理',color:'#2468D9'}]});
        if(reply.index!==1)return;
      }
      if(this.store!==store||book!==this.ledgerID||this.page!=='周期提醒')throw new Error('已切换页面或账本，请重新选择');
      await store.update((l:Ledger)=>advanceRecurring(l,r));
      this.toast(r.frequency==='ONCE'?'已处理，未生成账单':'已顺延至下一期，未生成账单');
    });
  }
  @Builder reminderEditor(){
    Column({space:14}){
      Row(){
        Text(this.recurringID?'修改提醒':'添加提醒').fontSize(18).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1)
        Button('取消').quietButton().height(36).fontSize(13).enabled(!this.busy).onClick(()=>this.reminderDraft())
      }.width('100%')
      this.input({label:'提醒名称',value:this.recurringTitle,change:(v:string)=>this.recurringTitle=v})
      this.input({label:'金额（元）',controlID:'提醒金额',value:this.recurringAmount,change:(v:string)=>this.recurringAmount=v})
      this.input({label:'下次日期 YYYY-MM-DD',value:this.recurringDate,change:(v:string)=>this.recurringDate=v})
      Row({space:8}){
        Button('每月').ballChoiceStyle(this.recurringFrequency==='MONTHLY').onClick(()=>this.recurringFrequency='MONTHLY')
        Button('每年').ballChoiceStyle(this.recurringFrequency==='YEARLY').onClick(()=>this.recurringFrequency='YEARLY')
        Button('单次').ballChoiceStyle(this.recurringFrequency==='ONCE').onClick(()=>this.recurringFrequency='ONCE')
      }.width('100%')
      if(this.recurringID&&this.priorReminder&&!this.priorReminder.enabled){
        this.hint('修改日期或频率后重新启用，只改名称或金额会保留已完成状态。')
      }
      Button('保存提醒').actionButton().width('100%').enabled(!this.busy&&!!this.recurringTitle.trim()&&!!this.recurringAmount.trim()&&!!this.recurringDate.trim()).onClick(()=>this.commitRecurring())
    }.glassPanel()
  }
  @State savingGoals:SavingsGoal[]=[];
  @State savingID:string='';
  @State savingName:string='';
  @State savingTarget:string='';
  @State savingAmount:string='0';
  @State savingDeadline:string='';
  private savingScope:string='';
  private clearSaving():void{
    this.savingID='';this.savingName='';this.savingTarget='';this.savingAmount='0';this.savingDeadline='';
  }
  private editSaving(g?:SavingsGoal):void{
    this.savingID=g?.id||util.generateRandomUUID(true);
    this.savingName=g?.title||'';this.savingTarget=g?moneyText(g.target):'';
    this.savingAmount=g?moneyText(g.saved):'0';
    this.savingDeadline=g?.deadline||this.planToday().slice(0,4)+'-12-31';
  }
  private async openSavings():Promise<void>{
    await this.run(async()=>{
      const scope=this.trackerKey(),items=await readSavings(this.context(),scope);
      if(this.privacyBlocked||this.page!=='设置'||scope!==this.trackerKey())return;
      this.clearSaving();this.savingScope=scope;this.savingGoals=items;this.navigate('存钱计划');
    });
  }
  private async changeGoal(remove?:SavingsGoal):Promise<void>{
    await this.run(async()=>{
      const scope=this.savingScope;
      if(!scope||this.privacyBlocked||scope!==this.trackerKey()||this.page!=='存钱计划')return;
      let next:SavingsGoal[]=[];
      if(remove){
        const reply=await this.protectedDialog({title:'移除这项目标？',message:'会删除这项本机存钱进度，账单和余额保持不变。',
          buttons:[{text:'取消',color:'#65717F'},{text:'移除',color:'#C9482F'}]});
        if(reply.index!==1)return;
        next=changeSavings(this.savingGoals,remove,'remove');
      }else{
        const amount=this.savingAmount.trim();
        const item:SavingsGoal={id:this.savingID,title:this.savingName.trim(),target:parseMoney(this.savingTarget),
          deadline:this.savingDeadline.trim(),saved:/^0{1,9}(\.0{1,2})?$/.test(amount)?0:parseMoney(amount)};
        next=changeSavings(this.savingGoals,item,this.savingGoals.some((g:SavingsGoal)=>g.id===item.id)?'update':'create');
      }
      if(this.privacyBlocked||scope!==this.trackerKey()||this.page!=='存钱计划'||!this.captureAppForeground)return;
      await writeSavings(this.context(),scope,this.savingGoals,next);
      this.savingGoals=next;this.clearSaving();this.toast('仅更新本机进度，余额不变');
    });
  }
  @Builder savingPage(){
    this.header('存钱计划',true)
    Column({space:12}){
      Text(this.displayLedger.name('ledger',this.ledgerID)+' · 本机目标').fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).width('100%')
      Text('仅跟踪当前已存总额。不会划款、生成流水或改变余额，不随账本同步或导出。')
        .fontSize(13).lineHeight(20).fontColor($r('app.color.soft')).width('100%')
      if(this.savingID){
        this.input({label:'目标名称（最多 40 字）',value:this.savingName,change:(s:string)=>this.savingName=s})
        this.input({label:'目标金额（元）',value:this.savingTarget,change:(s:string)=>this.savingTarget=s})
        this.input({label:'目标日期 YYYY-MM-DD',value:this.savingDeadline,change:(s:string)=>this.savingDeadline=s})
        this.input({label:'当前已存总额（元）',value:this.savingAmount,change:(s:string)=>this.savingAmount=s})
        Row({space:10}){
          Button('取消').quietButton().layoutWeight(1).enabled(!this.busy).onClick(()=>this.clearSaving())
          Button('保存进度').actionButton().layoutWeight(1).enabled(!this.busy).onClick(()=>this.changeGoal())
        }.width('100%')
      }else{
        Button('新增目标').quietButton().width('100%').enabled(!this.busy).onClick(()=>this.editSaving())
      }
    }.glassPanel()
    if(!this.savingID){
      ForEach(this.savingGoals,(g:SavingsGoal)=>{
        Column({space:10}){
          Text(g.title).fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).width('100%')
          Text('已存 ¥'+moneyText(g.saved)+' / ¥'+moneyText(g.target)).fontSize(16).fontColor($r('app.color.ink')).width('100%')
          Progress({value:Math.min(g.target,g.saved),total:g.target,type:ProgressType.Linear}).color($r('app.color.brand')).width('100%')
          Text(g.deadline+' · '+savingsStatus(g,this.planToday())).fontSize(14).fontColor($r('app.color.soft')).width('100%')
          Row(){
            Button('更新进度').quietButton().height(40).fontSize(14).enabled(!this.busy).onClick(()=>this.editSaving(g))
            Blank()
            Button('移除目标').quietButton().height(40).fontSize(14).backgroundColor(Color.Transparent).fontColor($r('app.color.expense'))
              .enabled(!this.busy).onClick(()=>this.changeGoal(g))
          }.width('100%')
        }.glassPanel().margin({top:12})
      },(g:SavingsGoal)=>JSON.stringify([g,this.planToday()]))
    }
  }
  @State trackingPlans:ExpensePlan[]=[];
  @State trackerMode:string='';
  @State trackerFocus:string='';
  @State trackerPicked:string='';
  @State trackerSearch:string='';
  @State trackerCount:string='3';
  @State trackerFirst:string='';
  @State trackerAmount:string='';
  @State trackerLimit:number=16;
  private trackingScope:string='';
  private trackerKey():string {
    const member=this.activeFamilyID?this.familyProfile?.memberID||'':'';
    if(member!==this.displayLedger.familyMemberID)throw new Error('成员已切换，请重新打开');
    return trackerScope(this.store.storageNamespace,this.ledgerID,this.activeFamilyID,member);
  }
  private resetTracker():void{
    this.trackerMode='';this.trackerFocus='';this.trackerPicked='';this.trackerSearch='';
    this.trackerFirst=this.planToday();this.trackerCount='3';this.trackerAmount='';this.trackerLimit=16;
  }
  private async openTracker():Promise<void>{
    await this.run(async()=>{
      const scope=this.trackerKey(),rows=await readPlans(this.context(),scope);
      if(this.page!=='设置'||scope!==this.trackerKey())return;
      this.resetTracker();this.trackingPlans=rows;this.trackingScope=scope;this.navigate('分期与报销');
    });
  }
  private trackerRows():LedgerRecord[]{
    return trackerCandidates(this.displayLedger,this.ledgerID,this.trackingPlans,this.trackerMode==='到账'?'INCOME':'EXPENSE',this.trackerSearch);
  }
  private trackerList():PlanStatus[]{
    return this.trackingPlans.map((p:ExpensePlan)=>planStatus(this.displayLedger,this.ledgerID,this.trackingPlans,p));
  }
  private trackerSelect(row:LedgerRecord):void{
    try{
      if(this.trackerMode==='到账'){
        const room=incomeRoom(this.displayLedger,this.ledgerID,this.trackingPlans,row.entity_id);
        const target=this.trackerList().find((v:PlanStatus)=>v.expense===this.trackerFocus);
        if(!target||target.invalid||target.left<=0||room<=0)throw new Error('该笔收入或支出没有可分配金额');
        if(target.claims.some((c:Repayment)=>c.income===row.entity_id))throw new Error('这笔到账已关联过，调整金额请先解除关联');
        this.trackerAmount=moneyText(Math.min(room,target.left));
      }else{
        const day=dateText(num(row,'occurred_at')).slice(0,10);
        this.trackerFirst=this.planToday()<day?day:this.planToday();
      }
      this.trackerPicked=row.entity_id;
    }catch(e){this.toast((e as Error).message);}
  }
  private trackerPreview():string {
    try{
      if(this.trackerMode==='到账'){
        const room=incomeRoom(this.displayLedger,this.ledgerID,this.trackingPlans,this.trackerPicked);
        return '到账可分配 ¥'+moneyText(room)+' · 同一笔收入可分摊至多笔支出';
      }
      const p=expensePlan(this.displayLedger,this.ledgerID,this.trackerPicked,this.trackerMode,this.trackerFirst,Number(this.trackerCount));
      const lines=installments(p);
      const total='扣除已关联退款后 ¥'+moneyText(p.total);
      if(!lines.length)return total;
      return total+' · 首期 ¥'+moneyText(lines[0].amount)+' · 末期 '+lines[lines.length-1].due+' 到期';
    }catch(e){return (e as Error).message;}
  }
  private async applyTracker(action:string,id:string='',income:string='',value:number=0):Promise<void>{
    await this.run(async()=>{
      const scope=this.trackingScope;
      const ledger=this.displayLedger;
      if(scope!==this.trackerKey()||this.page!=='分期与报销')throw new Error('账本已切换，请重新核对');
      let next:ExpensePlan[]=[];
      if(action==='create'){
        const p=expensePlan(ledger,this.ledgerID,this.trackerPicked,this.trackerMode,this.trackerFirst,Number(this.trackerCount));
        next=parseTracking(JSON.stringify([p].concat(this.trackingPlans)));
      }else if(action==='link'){
        next=changePlan(ledger,this.ledgerID,this.trackingPlans,this.trackerFocus,'link',this.trackerPicked,parseMoney(this.trackerAmount));
      }else{
        if(action==='remove'||action==='unlink'){
          const result=await this.protectedDialog({
            title:action==='remove'?'移除这项本机计划？':'解除这笔到账的关联？',
            message:'仅清除本机对应的跟踪信息，原始账单、余额和预算保持不变。',
            buttons:[{text:'取消',color:'#65717F'},{text:'确认',color:'#C9482F'}]});
          if(result.index!==1)return;
        }
        next=changePlan(ledger,this.ledgerID,this.trackingPlans,id,action,income,value);
      }
      if(this.page!=='分期与报销'||scope!==this.trackerKey()||ledger!==this.displayLedger)throw new Error('账本已改变，请重新核对');
      await writePlans(this.context(),scope,this.trackingPlans,next);
      this.trackingPlans=next;
      if(action==='create'||action==='link'||action==='remove')this.resetTracker();
      this.toast('已更新本机进度，未改动流水');
    });
  }
  @Builder trackerPicker(){
    Column({space:12}){
      Row(){
        Text(this.trackerMode==='到账'?'选择报销到账收入':'选择已有支出 · '+this.trackerMode)
          .fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1)
        Button('取消').quietButton().height(38).enabled(!this.busy).onClick(()=>this.resetTracker())
      }.width('100%')
      if(this.trackerFocus){
        Text('对应支出 · '+this.reviewLabel(this.displayLedger.find('txn',this.trackerFocus))).fontSize(14).fontColor($r('app.color.soft')).width('100%')
      }
      if(this.trackerPicked){
        Text(this.reviewLabel(this.displayLedger.find('txn',this.trackerPicked))).fontSize(15).fontColor($r('app.color.ink')).width('100%')
        Button('重新选择').quietButton().fontSize(14).height(38).enabled(!this.busy).onClick(()=>this.trackerPicked='')
        if(this.trackerMode==='分期'){
          this.input({label:'分期期数（2 至 120 期）',value:this.trackerCount,change:(s:string)=>this.trackerCount=s})
          this.input({label:'首期日期 YYYY-MM-DD',value:this.trackerFirst,change:(s:string)=>this.trackerFirst=s})
        }else if(this.trackerMode==='到账'){
          this.input({label:'本次分配金额（元）',value:this.trackerAmount,change:(s:string)=>this.trackerAmount=s})
        }
        this.hint(this.trackerPreview())
        Button(this.trackerMode==='到账'?'确认关联到账':'保存'+this.trackerMode+'计划').actionButton().width('100%').enabled(!this.busy)
          .onClick(()=>this.applyTracker(this.trackerMode==='到账'?'link':'create'))
      }else{
        TextInput({text:this.trackerSearch,placeholder:'商户、金额、时间或备注'}).height(44).fontSize(15).backgroundColor($r('app.color.field'))
          .onChange((s:string)=>{this.trackerSearch=s;this.trackerLimit=16;})
        if(!this.trackerRows().length){this.hint(this.trackerMode==='到账'?'暂无符合条件的收入，退款和转账不参与分摊。':'暂无可选支出，已关联计划的流水不会重复出现。')}
        ForEach(this.trackerRows().slice(0,this.trackerLimit),(r:LedgerRecord)=>{
          Row({space:12}){
            Text(this.reviewLabel(r)).layoutWeight(1).fontSize(15).lineHeight(22).fontColor($r('app.color.ink'))
            this.uiGlyph('chevron',15,$r('app.color.soft'))
          }.width('100%').constraintSize({minHeight:46}).enabled(!this.busy).onClick(()=>this.trackerSelect(r))
          Divider().color($r('app.color.divider'))
        },(r:LedgerRecord)=>r.entity_id)
        if(this.trackerRows().length>this.trackerLimit){Button('加载更多').quietButton().width('100%').onClick(()=>this.trackerLimit+=24)}
      }
    }.glassPanel().alignItems(HorizontalAlign.Start)
  }
  @Builder trackerRow(v:PlanStatus){
    Column({space:10}){
      Text(v.kind+' · '+(v.label||'原流水已变更')).fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).width('100%')
      if(v.invalid){this.hint('关联流水已变动，已暂停计算。请核对原单后移除并重建本机计划。')}
      else{
        Text((v.kind==='分期'?'待还':'待报销')+' ¥'+moneyText(v.left)+' / ¥'+moneyText(v.total)+(v.nextDate?' · 下期 '+v.nextDate:''))
          .fontSize(15).fontColor($r('app.color.soft')).width('100%')
        Progress({value:v.total-v.left,total:v.total,type:ProgressType.Linear}).color($r('app.color.brand')).width('100%')
        if(this.trackerFocus===v.expense){
          ForEach(v.installments,(i:PlanPeriod)=>{
            Row({space:8}){
              Text(i.index+' 期 · '+i.due+' · ¥'+moneyText(i.amount)).layoutWeight(1).fontSize(14)
                .fontColor(!i.done&&i.due<this.planToday()?$r('app.color.expense'):$r('app.color.ink'))
              Button(i.done?'撤销已还':'标记已还').quietButton().height(38).fontSize(13).enabled(!this.busy)
                .onClick(()=>this.applyTracker(i.done?'undo':'paid',v.expense,'',i.index))
            }.width('100%')
          },(i:PlanPeriod)=>i.index+'|'+i.done)
          ForEach(v.claims,(c:Repayment)=>{
            Row({space:8}){
              Text('已分配 ¥'+moneyText(c.minor)+' · '+this.reviewLabel(this.displayLedger.find('txn',c.income))).layoutWeight(1).fontSize(14).fontColor($r('app.color.ink'))
              Button('解除').quietButton().height(38).fontSize(13).enabled(!this.busy).onClick(()=>this.applyTracker('unlink',v.expense,c.income))
            }.width('100%')
          },(c:Repayment)=>c.income)
          if(v.kind==='报销'&&v.left>0){
            Button('关联已入账收入').quietButton().width('100%').height(40).enabled(!this.busy).onClick(()=>this.trackerMode='到账')
          }
        }
      }
      Row(){
        if(!v.invalid){
          Button(this.trackerFocus===v.expense?'收起':'查看进度').quietButton().height(40).fontSize(14).enabled(!this.busy)
            .onClick(()=>this.trackerFocus=this.trackerFocus===v.expense?'':v.expense)
        }
        Blank()
        Button('移除计划').quietButton().height(40).fontSize(14).backgroundColor(Color.Transparent).fontColor($r('app.color.expense')).enabled(!this.busy)
          .onClick(()=>this.applyTracker('remove',v.expense))
      }.width('100%')
    }.glassPanel().margin({top:12})
  }
  @Builder trackerPage(){
    this.header('分期与报销',true)
    if(this.trackerMode){this.trackerPicker()}
    else{
      Column({space:10}){
        Text(this.displayLedger.name('ledger',this.ledgerID)+' · 本机计划').fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).width('100%')
        Text('关联已记支出，按月等额分期或跟踪报销到账。仅保存在本机，不同步、不随账本导出，不会新增流水或改动余额。')
          .fontSize(13).lineHeight(20).fontColor($r('app.color.soft')).width('100%')
        if(this.activeFamilyID){this.hint('家庭账本只能选择自己记录的流水。')}
        Row({space:10}){
          Button('新增分期').quietButton().layoutWeight(1).enabled(!this.busy).onClick(()=>{this.resetTracker();this.trackerMode='分期';})
          Button('跟踪报销').quietButton().layoutWeight(1).enabled(!this.busy).onClick(()=>{this.resetTracker();this.trackerMode='报销';})
        }.width('100%')
      }.glassPanel()
      ForEach(this.trackerList(),(v:PlanStatus)=>{this.trackerRow(v)},(v:PlanStatus)=>JSON.stringify(v))
    }
  }
  @Builder recurringPage(){
    this.header('周期提醒',true)
    if(this.activeFamilyID){this.hint('这里的提醒会写入家庭空间，安卓端不接收家庭提醒。个人提醒请切回个人账本设置。')}
    if(this.scheduleIssue('提醒')){this.hint(this.scheduleIssue('提醒'))}
    else if(this.reminderEditing){this.reminderEditor()}
    else{
      Column({space:12}){
        Row({space:10}){
          this.uiGlyph('clock',22,$r('app.color.brand'))
          Text(this.planDueCount()?this.planDueCount()+' 项到期待处理':this.currentReminders().length?'暂无到期提醒':'还没有周期提醒')
            .fontSize(18).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1)
          Button('添加提醒').actionButton().fontSize(14).height(40).enabled(!this.busy).onClick(()=>this.reminderDraft(undefined,true))
        }.width('100%')
        this.hint(this.currentReminders().length?'核对实际扣款后再处理。提醒不会自动入账，逾期计划一次顺延到下个未到期日。':'可以添加订阅、房租或还款计划，提醒不会自动入账。')
        Divider().color($r('app.color.divider'))
        Row(){
          Text('后台系统提醒').fontSize(16).fontColor($r('app.color.ink')).layoutWeight(1)
          Toggle({type:ToggleType.Switch,isOn:this.backgroundReminders}).selectedColor($r('app.color.brand')).enabled(!this.busy).onChange((v:boolean)=>this.setBackgroundReminders(v))
        }.width('100%')
        Text(this.reminderStatus||'到期日 09:00 提醒，通知不显示金额和商户。').id('reminder-status').fontSize(14).lineHeight(21).fontColor($r('app.color.soft')).width('100%')
        Flex({wrap:FlexWrap.Wrap}){
          Button('发送测试提醒（15 秒）').quietButton().height(40).fontSize(14).enabled(!this.busy).onClick(()=>this.testReminder(false))
          if(this.isolatedReminderTest()){
            Button('测试到期预约').quietButton().height(40).margin({left:6}).enabled(!this.busy).onClick(()=>this.testReminder(true))
            Button('日历送达测试').quietButton().height(40).margin({left:6}).enabled(!this.busy).onClick(()=>this.openCalendar())
          }
        }.width('100%')
        if(this.reminderTestStatus){
          Text(this.reminderStatus.includes('1700002')&&this.reminderTestStatus.includes('1700002')?this.reminderTestStatus.split('。')[0]+'。':this.reminderTestStatus).id('reminder-test-status').fontSize(14).lineHeight(21).fontColor($r('app.color.ink')).width('100%')
        }
        if(!this.backgroundReminders&&this.currentReminders().some((r:Recurring)=>r.enabled&&r.nextDate>=this.planToday())){
          Text('也可以把下次提醒添加到系统日历。仅预填时间和「归账提醒」，需在日历确认保存，之后单独管理。').fontSize(13).lineHeight(20).fontColor($r('app.color.soft')).width('100%')
        }
        if(this.calendarStatus){Text(this.calendarStatus).id('calendar-status').fontSize(14).fontColor($r('app.color.ink')).width('100%')}
      }.glassPanel().alignItems(HorizontalAlign.Start)
      ForEach(this.currentReminders(),(r:Recurring)=>{
        Column({space:10}){
          Row({space:12}){
            Text(r.title).fontSize(17).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1)
            Text('¥'+moneyText(r.amountMinor)).fontSize(18).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).constraintSize({maxWidth:'56%'})
          }.width('100%')
          Row({space:8}){
            Text(r.nextDate+' · '+(r.frequency==='MONTHLY'?'每月':r.frequency==='YEARLY'?'每年':'单次')).fontSize(14).fontColor($r('app.color.soft')).layoutWeight(1)
            Text(this.planStatus(r)).fontSize(14).fontColor(r.enabled&&r.nextDate<=this.planToday()?$r('app.color.expense'):$r('app.color.soft'))
          }.width('100%')
          if(previewReminder(r)){Text(previewReminder(r)).fontSize(13).fontColor($r('app.color.soft')).width('100%')}
          Flex({wrap:FlexWrap.Wrap}){
            if(r.enabled){
              Button(r.frequency==='ONCE'?'已处理':'已处理，顺延').quietButton().height(40).fontSize(14).margin({right:8,top:4}).enabled(!this.busy).onClick(()=>this.handleReminder(r))
            }
            if(r.enabled&&!this.backgroundReminders&&r.nextDate>=this.planToday()){
              Button('添加到系统日历').quietButton().height(40).fontSize(14).margin({right:8,top:4}).enabled(!this.busy).onClick(()=>this.openCalendar(r))
            }
            Button('修改').quietButton().height(40).fontSize(14).margin({right:8,top:4}).enabled(!this.busy).onClick(()=>this.reminderDraft(r))
            if(!this.activeFamilyID){
              Button('移除计划').quietButton().height(40).fontSize(14).fontColor($r('app.color.expense')).backgroundColor(Color.Transparent)
                .margin({top:4}).enabled(!this.busy).onClick(()=>this.removePlan(r))
            }
          }.width('100%')
        }.glassPanel().margin({top:14}).alignItems(HorizontalAlign.Start)
      },(r:Recurring)=>JSON.stringify([r.id,r.nextDate,r.enabled,this.planToday(),this.activeFamilyID,this.displayLedger.state.clock]))
    }
  }
  @Builder proPage(){
    this.header('归账 Pro',true)
    Column({space:16}){Text(this.proHolder||'免费版').fontSize(25).fontWeight(FontWeight.Medium);if(this.proHolder){Text(this.proHolder).fontColor($r('app.color.brand'))}
 Text(PRICING_SUMMARY).fontSize(20).fontColor($r('app.color.brand'))
 this.hint('月度 31 天，年度 365 天，终身一次买断；手动购买，不自动扣费。新方案暂未开放付款。')
 ForEach(PLATFORM_PREMIUM['harmony'],(feature:string)=>{Text('· '+PRO_FEATURES[feature]).width('100%').fontSize(15)},(feature:string)=>feature)
 this.hint('原有买断和内测权益永久保留。基础识别、导入修正与去重、已有家庭、完整导出、备份恢复和 NAS 同步免费；基础成本及收益正确计算持续免费。鸿蒙商店支付尚待接入，真实收款暂未开放。已有永久激活码可在此验证。');this.input({label:'激活码',value:this.proCode,change:(v:string)=>this.proCode=v});Button('验证并激活').actionButton().width('100%').onClick(()=>this.activate())}.glassPanel()
  }
  @Builder exportPage(){
    this.header('导出与备份',true)
    Column({space:14}){
      Text(this.displayLedger.name('ledger',this.ledgerID)+' · '+this.rows.filter((r:LedgerRecord)=>str(r,'ledger_id')===this.ledgerID).length+' 笔').fontSize(19).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).width('100%')
      this.hint('包含当前账本全部月份的有效流水。要导出某段时间或分类，可在搜索流水中先筛选。')
      Row({space:10}){
        Button('导出 CSV').quietButton().layoutWeight(1).onClick(()=>this.exportBills())
        Button('导出 JSON').quietButton().layoutWeight(1).onClick(()=>this.exportJSON())
      }.width('100%')
      this.hint('CSV 标明退款及原单序号。安卓通用 JSON 不保留退款关联，完整迁移请用 NAS 同步或本机备份。')
    }.glassPanel()
    this.section('完整备份')
    Column({space:14}){
      this.hint(this.activeFamilyID?'仅包含当前家庭空间。恢复个人备份请先切回个人空间。':'包含个人空间所有账本、已删除记录、分类和导入历史。与家庭空间分开保存。')
      Button('备份本机账本').quietButton().width('100%').onClick(()=>this.exportBackup())
      if(!this.activeFamilyID){Button('从备份合并恢复').quietButton().width('100%').onClick(()=>this.importBackup())}
      this.hint('备份含账单明细，请妥善保存。恢复前会展示合并范围，由你确认。')
    }.glassPanel()
  }
  @State protectedClock:boolean=false;
  private protectedClockValue:number=0;
  @Builder protectedClockView(){
    Scroll(){
      Column({space:8}){
        Text('交易时间').fontSize(21).fontColor($r('app.color.ink')).fontWeight(FontWeight.Medium)
        DatePicker({start:new Date(2000,0,1),end:new Date(2099,11,31),selected:new Date(this.protectedClockValue)})
          .height(160).onDateChange((d:Date)=>{
            const value=new Date(this.protectedClockValue);
            this.protectedClockValue=value.setFullYear(d.getFullYear(),d.getMonth(),d.getDate());
          })
        TimePicker({selected:new Date(this.protectedClockValue)}).useMilitaryTime(true)
          .height(135).onChange((time:TimePickerResult)=>{
            this.protectedClockValue=new Date(this.protectedClockValue).setHours(time.hour,time.minute);
          })
        Row({space:10}){
          Button('取消').quietButton().layoutWeight(1).onClick(()=>this.protectedClock=false)
          Button('确定').actionButton().layoutWeight(1).onClick(()=>{
            if(!this.privacyBlocked&&this.captureAppForeground&&this.page==='记一笔'&&this.protectedClock&&!this.busy){
              this.time=dateText(this.protectedClockValue);this.creationCandidate='';
            }
            this.protectedClock=false;
          })
        }.width('100%')
      }.glassPanel().constraintSize({maxWidth:460})
    }.padding(22).width('100%').layoutWeight(1)
  }
  @Builder privateDialogView(){
    Scroll(){
      Column({space:12}){
        Text(this.privateOptions?.title||'请确认').fontSize(22).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).width('100%')
        Text(this.privateOptions?.message||'').fontSize(16).lineHeight(24).fontColor($r('app.color.ink')).width('100%')
        ForEach(this.privateOptions?.buttons||[],(item:promptAction.Button,index:number)=>{
          Button(item.text).quietButton().fontColor(item.color).width('100%').onClick(()=>this.closePrivateDialog(index))
        },(item:promptAction.Button,index:number)=>String(index))
      }.glassPanel().constraintSize({maxWidth:460})
    }.padding(22).width('100%').layoutWeight(1)
  }
  @Builder privacyShield(){
    Scroll(){
      Column({space:14}){
        Column(){this.uiGlyph('lock',30,$r('app.color.brand'))}
          .width(60).height(60).borderRadius(30).justifyContent(FlexAlign.Center).backgroundColor($r('app.color.brand_soft'))
        Text(this.blindWriting?'临时记一笔':'归账已锁定').fontSize(23).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
        if(this.blindWriting){
          Row({space:10}){
            Button('支出').ballChoiceStyle(!this.blindIncome).onClick(()=>this.blindIncome=false)
            Button('收入').ballChoiceStyle(this.blindIncome).onClick(()=>this.blindIncome=true)
          }.width('100%')
          TextInput({text:this.blindAmount,placeholder:'金额（元）'}).id('privacy-blind-amount').type(InputType.NUMBER_DECIMAL)
            .height(52).fontSize(22).maxLength(12).onChange((value:string)=>this.blindAmount=value)
          TextInput({text:this.blindNote,placeholder:'备注（可选）'}).id('privacy-blind-note')
            .height(48).maxLength(100).onChange((value:string)=>this.blindNote=value)
          this.hint('仅临时保留一笔，解锁后还需核对入账。应用进程退出后暂存会丢失。')
          Button('暂存，解锁后核对').id('privacy-stage').actionButton().width('100%').onClick(()=>this.stageBlindEntry())
          Button('取消').quietButton().width('100%').onClick(()=>{this.clearBlindFields();this.privacyHint='';})
        }else{
          Text('使用系统身份验证查看账本').fontSize(15).fontColor($r('app.color.soft')).margin({bottom:8})
          Button(this.privacyBusy?'正在验证…':'验证并解锁').id('privacy-unlock').actionButton().width('100%')
            .enabled(!this.privacyBusy).onClick(()=>this.verifyPrivacy(true,this.privacySeconds))
          if(this.blindPending){
            Text('已暂存一笔，解锁后请核对').id('privacy-staged').fontSize(15)
              .fontColor($r('app.color.ink')).textAlign(TextAlign.Center).width('100%')
          }else{
            Button('临时记一笔').id('privacy-blind').quietButton().width('100%').enabled(!this.privacyBusy)
              .onClick(()=>{
                if(this.blindPending||this.privacyBusy||!this.privacyBlocked||!this.captureAppForeground)return;
                this.privacyHint='';this.blindWriting=true;
              })
          }
        }
        if(this.privacyHint){this.hint(this.privacyHint)}
      }.glassPanel().constraintSize({maxWidth:420})
    }.width('100%').layoutWeight(1).padding(20)
  }
  @Builder privacyControls(){
    Column({space:12}){
      Row(){
        this.uiGlyph('lock',20,$r('app.color.brand'))
        Text('隐私锁').fontSize(19).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1).margin({left:10})
        Text(this.privacyEnabled?'已开启':'未开启').fontSize(14).fontColor($r('app.color.soft'))
      }.width('100%')
      this.hint('使用系统锁屏密码、指纹或人脸验证。开启后保护本机所有账本，阻止账本截屏，隐藏闪控球明细。请保留可用的系统验证方式。')
      if(this.privacyEnabled){
        Text('离开归账后自动锁定').fontSize(15).fontColor($r('app.color.ink')).width('100%')
        Row({space:6}){
          ForEach(PRIVACY_DELAYS,(seconds:number)=>{
            Button(seconds===0?'立即':seconds===30?'30 秒':seconds===60?'1 分钟':'5 分钟')
              .id('privacy-delay-'+seconds).ballChoiceStyle(seconds===this.privacySeconds)
              .enabled(!this.privacyBusy&&!this.busy)
              .onClick(()=>{if(seconds!==this.privacySeconds)this.verifyPrivacy(true,seconds);})
          },(seconds:number)=>String(seconds))
        }.width('100%')
        this.hint('设备锁屏或重启归账后需重新验证。')
        Button('立即锁定').id('privacy-now').actionButton().width('100%').enabled(!this.privacyBusy&&!this.busy)
          .onClick(()=>this.lockPrivacy())
      }
      Button(this.privacyEnabled?'验证并关闭隐私锁':'验证并开启隐私锁').id('privacy-change').quietButton().width('100%')
        .enabled(!this.privacyBusy&&!this.busy).onClick(()=>this.verifyPrivacy(!this.privacyEnabled,0))
      if(this.privacyHint){this.hint(this.privacyHint)}
    }.glassPanel()
  }
  @Builder privacyPage(){
    this.header('隐私与数据',true)
    this.privacyControls()
    Column({space:6}){
      Text('数据由你保管').fontSize(19).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).width('100%')
      this.hint('仅主动添加的凭证会在本机保留压缩副本。删除账单后凭证仍保留，以便从回收站恢复。如需彻底移除，请先在账单编辑页删除对应凭证。')
      this.hint('账本保存在设备本机，可选配对 NAS。相册选图不会修改或删除原图。使用云端识别前会显示目标接口和发送内容。')
      Button('导出与备份').quietButton().width('100%').onClick(()=>this.navigate('导出与备份'))
    }.glassPanel().margin({top:14})
    this.section('按月清理流水')
    Column({space:12}){
      this.hint('只处理「'+this.displayLedger.name('ledger',this.ledgerID)+'」所选月份内可修改的账单。删除会同步到已配对设备，可在回收站逐笔恢复。')
      Button('删除 '+this.month+' 的账单').quietButton().backgroundColor($r('app.color.field')).fontColor($r('app.color.expense')).width('100%').onClick(()=>this.removeMonth())
    }.glassPanel()
  }
  @Builder settingShortcut(name:string,icon:string,color:string,action:()=>void){
    Column({space:8}){
      Column(){this.uiGlyph(icon,22,Color.White)}.width(40).height(40).borderRadius(20).backgroundColor(color).justifyContent(FlexAlign.Center)
      Text(name).fontSize(14).fontWeight(FontWeight.Medium).maxLines(1).fontColor($r('app.color.ink'))
    }.padding({top:15,bottom:15}).layoutWeight(1).borderRadius(18)
      .stateStyles({pressed:{.backgroundColor($r('app.color.field'))},normal:{.backgroundColor(Color.Transparent)}})
      .onClick(action)
  }
  @Builder settings(){
    this.header('设置')
    Row(){
      this.settingShortcut('快捷记账','scan','#3476E6',()=>this.navigate('快捷记账'))
      this.settingShortcut('分类管理','category','#138873',()=>{this.resetCategoryBrowser('EXPENSE');this.navigate('分类管理');})
      this.settingShortcut('NAS 同步','sync','#7257C6',()=>this.navigate('NAS 同步'))
    }.glassPanel().padding({left:6,right:6})
    GridRow({columns:{xs:1,sm:2},breakpoints:{value:['600vp'],reference:BreakpointsReference.ComponentSize},gutter:{x:18,y:0}}){
      GridCol(){
        Column(){
          this.settingGroup('账本与资产')
          if(this.capturePendingCount>0){
            Column(){this.settingsRow('待核对',this.capturePendingCount+' 笔','receipt',()=>this.navigate('待核对'))}.glassPanel().padding({left:16,right:16,top:3,bottom:3}).margin({bottom:12})
          }
          Column(){
            this.settingsRow('账本管理',this.displayLedger.name('ledger',this.ledgerID),'book',()=>this.navigate('账本管理'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('账户管理','','wallet',()=>this.navigate('账户管理'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('资产与余额','','coins',()=>this.navigate('资产'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('投资持仓','','growth',()=>this.navigate('投资持仓'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('家庭账本',this.activeFamilyID?'正在使用':this.familyProfile?'已连接':'','people',()=>this.navigate('家庭账本'))
          }.glassPanel().padding({left:16,right:16,top:3,bottom:3})
          this.settingGroup('预算与计划')
          Column(){
            this.settingsRow('预算','','chart',()=>this.navigate('预算'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('周期提醒','','clock',()=>this.navigate('周期提醒'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('分期与报销','关联已有流水','receipt',()=>this.openTracker())
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('存钱计划','本机进度','coins',()=>this.openSavings())
          }.glassPanel().padding({left:16,right:16,top:3,bottom:3})
        }.width('100%')
      }
      GridCol(){
        Column(){
          this.settingGroup('识别与整理')
          Column(){
            this.settingsRow('智能导入','','import',()=>this.navigate('智能导入'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('导入历史','查看与撤销','calendar',()=>this.navigate('导入历史'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('批量整理','','list',()=>{this.bulkIDs=[];this.bulkDestination='';this.bulkCategoryID='';this.resetReview();this.navigate('批量整理');})
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('分类规则','组合规则与纠错','filter',()=>this.navigate('分类规则'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('大模型识别','','spark',()=>this.navigate('大模型识别'))
          }.glassPanel().padding({left:16,right:16,top:3,bottom:3})
          this.settingGroup('统计与数据')
          Column(){
            this.settingsRow('高级统计与年度报告','','chart',()=>this.openAdvanced())
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('归账 Pro',this.proHolder||'免费版','pro',()=>this.navigate('归账 Pro'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('回收站','','trash',()=>this.navigate('回收站'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('导出与备份','CSV · JSON','receipt',()=>this.navigate('导出与备份'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('隐私与数据','','lock',()=>this.navigate('隐私与数据'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            this.settingsRow('诊断与反馈','','receipt',()=>this.navigate('诊断与反馈'))
            Divider().strokeWidth(0.5).color($r('app.color.row_line')).margin({left:42})
            Row({space:12}){
              this.settingIcon('swap')
              Text('减少动画').fontSize(16).fontColor($r('app.color.ink')).layoutWeight(1)
              Toggle({type:ToggleType.Switch,isOn:this.reduceMotion}).selectedColor($r('app.color.brand')).onChange((v:boolean)=>{
                this.reduceMotion=v;this.revealDock();this.uiPrefs?.put('reduce-motion',v).then(()=>this.uiPrefs?.flush());
              })
            }.width('100%').height(52)
          }.glassPanel().padding({left:16,right:16,top:3,bottom:3})
        }.width('100%')
      }
    }.width('100%')
    Text(this.versionLabel()).fontSize(13).fontColor($r('app.color.soft')).padding(20)
  }
  context():common.UIAbilityContext{return this.getUIContext().getHostContext() as common.UIAbilityContext;}
  async loadTools():Promise<void>{
    await diagnostics.open(this.context(),this.storageName);diagnostics.record('app_open','ok');
    try{await this.cloudSettings.open(this.context());const c=await this.cloudSettings.loadCloud();this.cloudURL=c.baseURL;this.cloudModel=c.model;this.cloudKey=c.apiKey;this.cloudOnly=c.cloudOnlyScreenshots;}catch{this.cloudInfo='安全设置暂不可用，请解锁设备后重新保存';}
    try{this.proCode=await this.uiPrefs?.get('pro-license','') as string||'';if(this.proCode){await this.pro.activate(this.proCode);this.proEnabled=this.pro.enabled;this.proHolder=this.pro.source;}}catch{this.proHolder=this.pro.enabled?this.pro.source:'';}
    this.investmentAccount=this.availableAccounts().find((r:LedgerRecord)=>str(r,'kind')==='INVESTMENT'&&str(r,'currency')==='CNY')?.entity_id||'';
    this.importAccount=this.availableAccounts()[0]?.entity_id||'';
  }
  async saveCloudSettings():Promise<void>{await this.run(async()=>{await this.cloudSettings.saveCloud(this.cloudConfig());this.cloudInfo='已保存到本机安全存储，不随账本同步';diagnostics.record('settings_save','ok');this.toast('设置已保存');});}
  async refreshQuotes():Promise<void>{await this.run(async()=>{const revision=++this.quoteRevision,account=this.investmentAccount,store=this.store;this.quoteMessage='';if(!this.investmentAccount)throw new Error('请先选择投资账户');const symbols=positions(trades(this.displayLedger,this.investmentAccount)).filter((p:Position)=>p.quantityText!=='0').map((p:Position)=>p.symbol);if(!symbols.length)throw new Error('此账户还没有持仓');const incoming=await new PublicQuoteClient().fetch(symbols);if(revision!==this.quoteRevision||account!==this.investmentAccount||store!==this.store||this.page!=='投资持仓')return;await store.update((l:Ledger)=>saveQuotes(l,incoming));const failures=incoming.filter((q:Quote)=>!!q.error).length;this.toast(failures?'更新完成，'+failures+' 项暂不可用，已有行情已保留':'每日行情已更新');});}
  async loadCatalog():Promise<void>{if(this.catalog.entries.length)return;const bytes=await this.context().resourceManager.getRawFileContent('fund-catalog.json');this.catalog=JSON.parse(util.TextDecoder.create('utf-8').decodeToString(bytes)) as FundCatalog;}
  // Device UI tests can substitute only the picker result, never parsed fields.
  // Private app files only. There is no Want parameter, external URI or cloud path.
  private localTestImages():string[] {
    if(!this.context().applicationInfo.debug||!this.storageName.startsWith('test-')||this.cloudOnly)return [];
    const ids=AppStorage.get<string>('privateBrokerFixtures');
    if(!ids)return [];
    AppStorage.set('privateBrokerFixtures','');
    const names=ids.split(',');
    if(names.length>10||names.some(n=>!/^[a-z0-9_-]{1,32}\.jpg$/.test(n)))throw new Error('无效的隔离图片');
    return names.map(n=>this.context().filesDir+'/test-broker-images/'+n);
  }
  private cancelHoldingImport():void{
    if(!this.holdingTotal||this.holdingCancelling)return;
    this.holdingCancelling=true;this.holdingSession++;
    if(!this.holdingLocal)this.cloud.cancel();
    importLiveProgress.stop().catch(()=>{});
  }
  @Builder holdingImportProgress(){
    Column({space:12}){
      Row({space:12}){
        this.uiGlyph('growth',22,$r('app.color.brand'))
        Text(this.holdingCancelling?'正在取消…':'持仓截图识别中').fontSize(17).fontWeight(FontWeight.Medium)
          .fontColor($r('app.color.ink')).layoutWeight(1)
        Text(this.holdingDone+' / '+this.holdingTotal+' 张').id('holding-import-count').fontSize(15)
          .fontColor($r('app.color.brand_deep')).fontWeight(FontWeight.Medium)
      }.width('100%')
      Progress({value:this.holdingDone,total:Math.max(this.holdingTotal,1),type:ProgressType.Linear})
        .color($r('app.color.brand')).backgroundColor($r('app.color.field')).width('100%')
      Row({space:10}){
        Text(this.holdingCancelling?'本次结果将丢弃，不会保存':(this.holdingLocal?'本机识别':'云端识别')+' · 核对后再保存')
          .fontSize(13).fontColor($r('app.color.soft')).layoutWeight(1)
        Button('取消识别').id('holding-import-cancel').quietButton().height(40).fontSize(14)
          .enabled(!this.holdingCancelling).onClick(()=>this.cancelHoldingImport())
      }.width('100%')
    }.glassPanel().constraintSize({maxWidth:500}).shadow({radius:18,color:'#160E2C53',offsetY:5})
  }
  async holdingScreenshot(useCloud:boolean):Promise<void>{await this.run(async()=>{
    if(!this.investmentAccount)throw new Error('请先选择投资账户');
    const session=++this.holdingSession,store=this.store,account=this.investmentAccount,book=this.ledgerID,origin=this.navigationToken;
    const current=():boolean=>session===this.holdingSession&&store===this.store&&account===this.investmentAccount&&book===this.ledgerID&&origin===this.navigationToken;
    const fixtures=useCloud?[]:this.localTestImages();
    const images=useCloud?this.holdingImages:fixtures.length?fixtures:await this.ocr.chooseImages(10);
    if(!current()||!images.length)return;
    if(images.length>10)throw new Error('每批最多选择 10 张图片');
    if(images.length>1)this.pro.require('holding_batch');
    const remote=useCloud||this.cloudOnly;
    this.holdingLocal=!remote;this.holdingDone=0;this.holdingCancelling=false;this.holdingTotal=images.length;
    const sources:HoldingSource[]=[],errors:string[]=[];
    const live=this.importProgressEnabled&&images.length>1&&!remote;
    try{
      if(live)await importLiveProgress.begin(images.length);
      for(let i=0;i<images.length;i++){
        if(!current())return;
        try{
          const found=remote?await this.cloud.holdings(images[i],this.cloudConfig()):await this.ocr.readHoldingsURI(images[i]);
          if(!current())return;
          if(!found.length)throw new Error('没有读到明确持仓');
          sources.push({index:i+1,candidates:found});
        }catch(e){
          if(!current()||(e as Error).message.includes('已取消云端识别'))return;
          errors.push('截图'+(i+1)+'：'+(e as Error).message);
        }
        this.holdingDone=i+1;
        if(live)await importLiveProgress.advance(i+1);
      }
    }finally{
      if(live)await importLiveProgress.stop();
      this.holdingTotal=0;this.holdingDone=0;this.holdingCancelling=false;
    }
    if(!current())return;
    // Keep the previous review intact if a second recognition pass is cancelled.
    const groups=holdingGroups(sources);
    this.holdingImages=images;this.lastHoldingImage=images[0];this.holdingRows=[];this.holdingCosts=[];this.holdingSelected=[];this.holdingMatches=[];this.holdingChoices={};
    this.holdingGroupsState=groups;this.holdingError=errors.join('；');this.holdingAt=dateText(Date.now());
    if(this.holdingGroupsState.some((g:HoldingGroup)=>g.requiresChoice)){this.navigate('持仓冲突核对');return;}
    await this.fillHoldingBatch();
  });}
  // Synthetic UI acceptance only; never enabled in release or in a real ledger namespace.
  async testHoldingReview():Promise<void>{
    if(!this.context().applicationInfo.debug||!this.storageName.startsWith('test-'))return;const raw=AppStorage.get<string>('guizhangTestHoldingSources');if(!raw)return;AppStorage.set('guizhangTestHoldingSources','');this.holdingChoices={};this.holdingGroupsState=holdingGroups(JSON.parse(raw) as HoldingSource[]);this.holdingAt='2026-10-20 12:00:00';this.holdingError='合成识别结果界面验收，不代表真实OCR';if(this.holdingGroupsState.some((g:HoldingGroup)=>g.requiresChoice))this.navigate('持仓冲突核对');else await this.fillHoldingBatch();
  }
  async fillHoldingBatch():Promise<void>{
    this.openingPriceDate='';this.holdingSelected=[];this.holdingRows=resolveHoldingGroups(this.holdingGroupsState,this.holdingChoices);this.holdingCosts=this.holdingRows.map((h:HoldingCandidate)=>h.costMinor===null?'':moneyText(h.costMinor));this.holdingFeeInputs=this.holdingRows.map(()=>'0');this.exchangeChoices=this.holdingRows.map(()=>[] as ExchangeEntry[]);this.holdingCostChoices=this.holdingRows.map((h:HoldingCandidate)=>costNeedsReview(h.costMinor,h.marketValueMinor,h.profitMinor)?'':'KEEP');if(!this.privacyEnabled&&this.context().applicationInfo.debug&&this.storageName.startsWith('test-'))console.info('GU_TEST_HOLDING_DEFAULTS '+JSON.stringify(this.holdingCostChoices));
    if(!this.holdingRows.length)this.holdingError=this.holdingError||'没有读到明确持仓，可重新选图或手动新增';
    this.navigate('持仓截图核对');try{await this.matchHoldings();}catch{this.holdingError+='；名称库暂不可用，已读字段保留，请手填代码';}
    this.holdingSelected=this.holdingRows.map((_h:HoldingCandidate,i:number)=>i).filter((i:number)=>this.holdingRows[i].importable!==false&&!!this.holdingMatches[i]?.automatic&&!!this.holdingRows[i].quantity&&this.holdingRows[i].costMinor!==null);
  }
  @Builder holdingConflicts(){
    this.header('持仓冲突核对',true)
    this.hint('相同持仓只保留一份快照，不累加数量或成本；无法确定身份时请分别核对代码。')
    this.hint(this.holdingError)
    ForEach(this.holdingGroupsState.filter((g:HoldingGroup)=>g.requiresChoice),(g:HoldingGroup)=>{
      Column({space:12}){Text(g.items[0].candidate.name).fontSize(18).fontWeight(FontWeight.Medium)
        ForEach(g.items,(item:HoldingBatchItem,index:number)=>{Text('截图'+item.source+' · '+item.candidate.quantity+'份 · 成本 '+(item.candidate.costMinor===null?'待核对':moneyText(item.candidate.costMinor))).fontSize(14).fontColor($r('app.color.soft'))},(item:HoldingBatchItem,index:number)=>String(index))
        Select(this.selectItems(['请选择一份快照']).concat(g.items.map((item:HoldingBatchItem,index:number):SelectOption=>({value:'采用截图'+item.source+'（第'+(index+1)+'项）'}))).concat(g.nameOnly?this.selectItems(['分别核对不同证券']):[])).id('holding-conflict-'+g.id).optionField().width('100%').onSelect((i:number)=>{this.holdingChoices[String(g.id)]=i===g.items.length+1?-1:i-1;})
      }.glassPanel().margin({top:14})
    },(g:HoldingGroup)=>String(g.id))
    Button('继续核对持仓').actionButton().width('100%').margin({top:16}).onClick(()=>this.run(async()=>this.fillHoldingBatch()))
  }
  async offlineExchangeChoices():Promise<void>{
    if(!this.exchangeCatalog.length){
      const bytes=await this.context().resourceManager.getRawFileContent('exchange-catalog.json');
      const stocks=JSON.parse(util.TextDecoder.create('utf-8').decodeToString(bytes)) as ExchangeCatalog;
      const all=stocks.entries.slice();
      try{
        await this.loadCatalog();
        for(const e of this.catalog.entries){
          if(investmentSection(codeMarket(e.code)+':'+e.code)!=='ETF'||!/ETF/i.test(e.name)||/联接|后端|场外/.test(e.name))continue;
          all.push({code:e.code,name:e.name,market:codeMarket(e.code),kind:'Fund'});
        }
      }catch{}
      this.exchangeCatalog=all;
    }
    this.exchangeChoices=this.holdingRows.map((h:HoldingCandidate)=>h.market&&h.market!=='FUND'&&h.importable!==false?localExchangeChoices(h.name,h.code,h.market,this.exchangeCatalog):[]);
  }
  async matchExchangeHolding(index:number):Promise<void>{await this.run(async()=>{const h=this.holdingRows[index];if(!h)return;const label=h.name,code=h.code;const result=await new ExchangeClient().match(label,code);if(this.holdingRows[index]!==h||h.name!==label||h.code!==code||this.page!=='持仓截图核对')return;this.exchangeChoices[index]=result.choices;this.exchangeChoices=this.exchangeChoices.slice();if(result.automatic)this.selectExchangeHolding(index,result.automatic);else this.toast(result.choices.length?'请从候选中确认证券代码':'未找到可靠候选，请手动填写');});}
  selectExchangeHolding(index:number,e:ExchangeEntry):void{this.holdingRows[index].code=e.code;this.holdingRows[index].name=e.name;this.holdingRows[index].market=e.market;
    this.holdingMatches[index]={automatic:null,choices:[],message:'已选 '+e.name+' · '+e.code+'，保存前请核对'};
    this.holdingMatches=this.holdingMatches.slice();this.exchangeChoices[index]=[];this.exchangeChoices=this.exchangeChoices.slice();
    this.holdingRows=this.holdingRows.slice();this.holdingRevision++;}
  async matchHoldings():Promise<void>{this.holdingRevision++;if(this.holdingRows.some((h:HoldingCandidate)=>!h.market||h.market==='FUND'))await this.loadCatalog();this.holdingMatches=this.holdingRows.map((h:HoldingCandidate)=>(h.market&&h.market!=='FUND')?{automatic:null,choices:[],message:'下方为本地候选，点选后填入代码和市场。未匹配时可手填或联网查询'}:matchFund(this.catalog,h.name,h.code));this.holdingRows=this.holdingRows.map((h:HoldingCandidate,i:number)=>{const exact=this.holdingMatches[i].automatic;if(exact){h.code=exact.code;h.name=exact.name;}return h;});
    if(this.holdingRows.some(h=>!!h.market&&h.market!=='FUND'))await this.offlineExchangeChoices();
  }
  chooseHoldingCost(i:number,choice:string):void {
    if(choice==='BROKER'){
      const h=this.holdingRows[i],value=impliedCost(h.marketValueMinor,h.profitMinor);
      if(value===null){this.toast('缺少可核对的市值或盈亏，请填写持仓总成本');return;}
      if(h.costMinor===null&&!this.holdingCosts[i].trim()){
        this.holdingCosts[i]=moneyText(value);this.holdingCosts=this.holdingCosts.slice();
        h.costMinor=value;this.holdingRows=this.holdingRows.slice();
      }
    }
    this.holdingCostChoices[i]=choice;this.holdingCostChoices=this.holdingCostChoices.slice();
    this.holdingFeeInputs[i]='0';this.holdingFeeInputs=this.holdingFeeInputs.slice();
  }
  updateHolding(index:number,field:string,value:string):void {
    const h=this.holdingRows[index];
    if(field==='quantity'){
      if(h.quantity===value)return;
      const next=changeHoldingQuantity(h,value);
      this.holdingRows[index]=next;this.holdingCosts[index]=next.costMinor===null?'':moneyText(next.costMinor);
      this.holdingCosts=this.holdingCosts.slice();this.chooseHoldingCost(index,'');
    }else if(field==='cost'){
      if(this.holdingCosts[index]===value)return;
      this.chooseHoldingCost(index,'');this.holdingCosts[index]=value;this.holdingCosts=this.holdingCosts.slice();
      try{h.costMinor=value.trim()?signedMoney(value):null;}catch{h.costMinor=null;}
      h.basis='手动核对持仓总成本';
    }else{
      if(field==='name')h.name=value;else if(field==='code')h.code=value;else if(field==='market')h.market=value;
      if(h.market&&h.market!=='FUND'){
        this.exchangeChoices[index]=localExchangeChoices(h.name,h.code,h.market,this.exchangeCatalog);
        this.exchangeChoices=this.exchangeChoices.slice();
        this.holdingMatches[index]={automatic:null,choices:[],message:'请核对证券名称、代码与所属市场'};
        this.holdingMatches=this.holdingMatches.slice();
      }
    }
    this.holdingRows=this.holdingRows.slice();
  }
  selectFund(index:number,entry:FundEntry):void {this.holdingRevision++;this.holdingRows[index].name=entry.name;this.holdingRows[index].code=entry.code;this.holdingRows=this.holdingRows.slice();this.holdingMatches[index]={automatic:entry,choices:[],message:'已手动确认基金名称与代码'}
 this.holdingMatches=this.holdingMatches.slice();}
  holdingReadyForUI(rows:HoldingCandidate[],selected:number[],choices:string[],fees:string[]):boolean {
    return reviewedHoldingSelectionReady(rows,selected,choices,fees);
  }
  selectedHoldingIndices():number[]{return Array.from(new Set(this.holdingSelected)).filter((i:number)=>Number.isInteger(i)&&i>=0&&i<this.holdingRows.length);}
  async commitHoldings():Promise<void>{await this.run(async()=>{const selected=this.selectedHoldingIndices();if(!reviewedHoldingSelectionReady(this.holdingRows,selected,this.holdingCostChoices,this.holdingFeeInputs))throw new Error('请核对持仓、费用、市场及重复代码');const at=parseDate(this.holdingAt);if(!at||at>Date.now())throw new Error('请填写有效的持仓校准时间，不能晚于现在');const quoteDate=this.openingPriceDate.trim();let skipped=0;await this.store.update((l:Ledger)=>selected.forEach((i:number)=>{const h=this.holdingRows[i],fee=this.cashNumber(this.holdingFeeInputs[i]||'0'),choice=this.holdingCostChoices[i];if(choice==='BROKER'||fee>0)this.pro.require('investment_review');const review=resolveCost(h.costMinor!,h.marketValueMinor,h.profitMinor,choice,fee,h.basis);const row=JSON.parse(JSON.stringify(h)) as HoldingCandidate;row.costMinor=review.costMinor;row.basis=review.note;saveOpening(l,util.generateRandomUUID(true),this.investmentAccount,row,at);
      if(quoteDate&&row.currentPrice&&!useOpeningPrice(l,this.investmentAccount,row.market+':'+row.code,row.currentPrice,quoteDate))skipped++;
    }));this.holdingSelected=[];this.refresh();this.navigate('投资持仓');this.toast('已记录 '+selected.length+' 项期初持仓'+(skipped?'，保留 '+skipped+' 项原报价状态':''));});}
  async chooseImport():Promise<void>{await this.run(async()=>{const parsed=await this.files.chooseAndRead(this.context());if(!parsed)return;const memory=readImportMemory(await this.uiPrefs?.get('import-learning-'+this.dataNamespace(),'[]') as string||'[]');this.importBatchID='';this.importItems=[];this.importParsed=parsed.table.transferJSON?parsed:restoreImportMemory(parsed,this.ledgerID,memory);this.importMappings=learnedImportCategories(this.importParsed,this.ledgerID,memory)
 this.importResult='';this.importPage=0;this.rebuildImport();diagnostics.record('import_parse','ok',0,parsed.rows.length);this.navigate('核对导入');});}
  dataNamespace():string{return this.storageName+'|'+(this.store.connection?.baseURL||'offline');}
  importIdentity(i:ImportPreviewRow):string{return JSON.stringify([i.row.occurredAt,i.row.amountMinor,i.row.direction,i.row.merchant,i.row.note,i.accountID,i.toAccountID,i.row.externalKey,i.duplicateID,i.duplicateVersion,i.restoreRow]);}
  rebuildImport(clearSelection:boolean=false):void {
    if(!this.importParsed)return;const prior=this.importItems;
    this.importSuggestions=[];
    if(!prior.length){this.preserveImportCategories=false;this.importScope=this.currentImportScope();this.importPage=0;this.importView='全部';}
    if(this.importScope!==this.currentImportScope()){this.toast('账本已变更，请重新选择文件');return;}
    const controls:Control[]=this.learningEnabled?this.savedControls():this.importParsed.rows.map((r)=>({ledger:this.ledgerID,direction:r.direction,merchant:merchantKey(r.merchant)||'',enabled:false,ignored:[]} as Control));
    const next=previewImport(this.importParsed,this.store.ledger,this.ledgerID,this.importAccount,this.importMappings,controls);
    this.importRevision++;
    this.importItems=next.map((i:ImportPreviewRow)=>{
      const old=prior[i.row.index];
      if(clearSelection)i.selected=false;
      else if(old&&old.row.index===i.row.index){
        const same=this.importIdentity(old)===this.importIdentity(i);
        i.allowDuplicate=old.allowDuplicate&&!i.exactDuplicate&&same;
        i.allowRestore=!!old.allowRestore&&!!i.restoreRow&&same;
        i.selected=old.selected&&importPickable(i);
      }
      return i;
    });
    this.clampImportPage();
  }
  changeImportPage(page:number,view:string):void{
    if(this.busy)return;
    this.importSuggestions=[];this.importRevision++;this.importPage=page;this.importView=view;
  }
  clampImportPage():void{this.importPage=Math.max(0,Math.min(this.importPage,Math.ceil(this.filteredImports().length/40)-1));}
  filteredImports():ImportPreviewRow[]{return this.importView==='全部'?this.importItems:this.importItems.filter((i:ImportPreviewRow)=>importInView(i,this.importView));}
  visibleImports():ImportPreviewRow[]{return this.filteredImports().slice(this.importPage*40,(this.importPage+1)*40);}
  importViewOptions():SelectOption[]{
    return IMPORT_VIEWS.map((v:string):SelectOption=>({value:v+' · '+this.importItems.filter((i:ImportPreviewRow)=>importInView(i,v)).length}));
  }
  selectImportAll(selected:boolean):void{
    if(this.busy)return;
    this.importSuggestions=[];this.importRevision++;
    this.importItems=selectImportRows(this.importItems,selected);this.importPage=0;
  }
  toggleImport(i:ImportPreviewRow,v:boolean):void{
    if(this.busy||i.selected===v||!importPickable(i)||this.importScope!==this.currentImportScope())return;
    i.selected=v;
    if(!v){i.allowRestore=false;i.allowDuplicate=false;}
    this.importSuggestions=this.importSuggestions.filter((s:ImportSuggestion)=>s.index!==i.row.index);
    this.importRevision++;this.importItems=this.importItems.slice();this.clampImportPage();
  }
  selectedImport():number{return this.importItems.filter((i:ImportPreviewRow)=>i.selected&&importPickable(i)).length;}
  importRiskText():string{
    const c=importCounts(this.importItems);
    const notes:string[]=[];
    if(c.errors)notes.push('待修正 '+c.errors);
    if(c.duplicates)notes.push('已存在 '+c.duplicates);
    if(c.suspected)notes.push('疑似重复 '+c.suspected);
    if(c.deleted)notes.push('可恢复 '+c.deleted);
    const remaining=c.unclassified-(this.preserveImportCategories?this.importItems.filter((i:ImportPreviewRow)=>!!sourceCategory(i)).length:0);
    if(remaining)notes.push('已选未分类 '+remaining);
    if(c.fallback)notes.push('已选默认账户 '+c.fallback);
    return notes.join(' · ');
  }
  importWarnings(i:ImportPreviewRow):string{
    if(!this.preserveImportCategories||!sourceCategory(i))return i.warnings.join('；');
    return i.warnings.filter((w:string)=>!w.startsWith('原分类「')).join('；');
  }
  importDirectionText(i:ImportPreviewRow):string{
    return i.row.ignored?'不计收支':i.row.direction==='TRANSFER'?'划转':i.row.direction==='INCOME'?'收入':i.row.direction==='EXPENSE'?'支出':'待核对';
  }
  importAccountText(i:ImportPreviewRow):string{
    if(i.row.ignored)return '不计收支';
    const from=this.displayLedger.name('account',i.accountID)||'待选账户';
    if(i.row.direction==='TRANSFER')return from+' → '+(this.displayLedger.name('account',i.toAccountID)||'待选账户');
    const original=this.preserveImportCategories?sourceCategory(i):'';
    return (original?'保留 '+original:this.categoryLabel(i.categoryID))+' · '+from+(i.fallbackAccount?'（默认）':'')+(i.row.excludeBudget?' · 不计预算':'');
  }
  originalImportText(i:ImportPreviewRow):string{
    const old=i.restoreRow||this.displayLedger.find('txn',i.duplicateID);
    if(!old||str(old,'ledger_id')!==this.ledgerID)return '';
    return (i.restoreRow?'恢复原账单 · ':'已有账单 · ')+this.reviewLabel(old)+' · '+
      (str(old,'to_account_id')?'转入 '+this.displayLedger.name('account',str(old,'to_account_id')):this.categoryLabel(str(old,'category_id')));
  }
  async confirmImportException(i:ImportPreviewRow):Promise<void>{
    if(this.busy||!i.selectable||i.exactDuplicate||(!i.restoreRow&&!i.duplicateID))return;
    const revision=this.importRevision,restore=!!i.restoreRow;
    const answer=await this.protectedDialog({
      title:restore?'选择恢复这笔原账单？':'确认为另一笔交易？',
      message:this.originalImportText(i)+'\n'+(restore?'原金额、时间、分类、账户和备注都会保留。确认导入后才恢复。':i.duplicateReason+'。请确认这是另一笔真实交易。'),
      buttons:[{text:'保留跳过',color:'#697382'},{text:restore?'选择恢复':'是另一笔',color:'#2864CA'}]
    });
    if(answer.index!==1)return;
    if(revision!==this.importRevision||this.importScope!==this.currentImportScope()||this.page!=='核对导入'||this.busy){this.toast('预览已变化，请重新核对');return;}
    if(restore)i.allowRestore=true;else i.allowDuplicate=true;
    this.toggleImport(i,true);
  }
  beginRepair(item:ImportPreviewRow):void {this.repairCategoryChanged=false;this.repairNature=this.importParsed?.table.rowOverrides?.['row:'+item.row.index]?.['nature']||'';this.importIndex=item.row.index;this.repairTime=item.row.occurredAt?dateText(item.row.occurredAt):'';this.repairAmount=item.row.amountMinor?moneyText(item.row.amountMinor):'';this.repairMerchant=item.row.merchant;this.repairNote=item.row.note;this.repairDirection=item.row.direction;this.repairAccount=item.accountID||this.importAccount;this.repairToAccount=item.toAccountID;this.repairCategory=item.categoryID;this.navigate('导入行修正');}
  saveRepair():void {try{if(!this.importParsed)return;const changes:Record<string,string>={'nature':this.repairNature,'time':this.repairTime,'amount':this.repairAmount,'merchant':this.repairMerchant,'note':this.repairNote,'direction':this.repairDirection,'account':this.displayLedger.name('account',this.repairAccount),'toAccount':this.repairDirection==='TRANSFER'?this.displayLedger.name('account',this.repairToAccount):''};if(this.repairCategoryChanged)changes['category']=this.repairCategory?this.categoryLabel(this.repairCategory):'';this.importParsed=repairImport(this.importParsed,this.importIndex,changes);this.rebuildImport();this.navigate('核对导入',true);this.toast('已重新校验这一行');}catch(e){this.toast((e as Error).message);}}
  setImportCategory(id:string):void{if(!this.mappingSource)return;this.importMappings[this.mappingSource]=id;this.importMappings=JSON.parse(JSON.stringify(this.importMappings)) as Record<string,string>;this.rebuildImport();}
  mappingKeys():string[]{const out:string[]=[];this.importItems.forEach((i:ImportPreviewRow)=>{const key=categoryMappingKey(i.row);if(i.selectable&&!i.restoreRow&&i.row.direction!=='TRANSFER'&&i.row.category&&!out.includes(key))out.push(key);});return out;}
  mappingLabel(key:string):string {
    const group=this.importItems.filter((i:ImportPreviewRow)=>i.selectable&&!i.restoreRow&&categoryMappingKey(i.row)===key);
    if(!group.length)return key;
    return group[0].row.category+' · '+this.importDirectionText(group[0])+' '+group.length+' 笔';
  }
  setColumn(field:string,index:number):void {try{if(!this.importParsed)return;const table=JSON.parse(JSON.stringify(this.importParsed.table)) as ImportTable;if(index===0){const mapping:Record<string,number>={};Object.keys(table.mapping).forEach((key:string)=>{if(key!==field)mapping[key]=table.mapping[key];});table.mapping=mapping;}else table.mapping[field]=index-1;const parsed=parseImport(table);this.importParsed=parsed;this.importBatchID='';this.rebuildImport();}catch(e){this.toast((e as Error).message);}}
  currentImportScope():string{return JSON.stringify([this.store.storageNamespace,this.dataNamespace(),this.activeFamilyID,this.ledgerID]);}
  importSuggestionFor(item:ImportPreviewRow):ImportSuggestion|undefined {
    if(this.importScope!==this.currentImportScope())return undefined;
    return this.importSuggestions.find((s:ImportSuggestion)=>s.index===item.row.index&&suggestionCurrent(s,item,this.store.ledger,this.ledgerID));
  }
  async suggestImportCategories():Promise<void>{await this.run(async()=>{
    this.pro.require('basic_import');this.pro.require('byok');
    const revision=this.importRevision,store=this.store,scope=this.importScope,page=this.importPage;
    if(!this.importParsed||scope!==this.currentImportScope())throw new Error('账本已变更，请重新选择文件');
    const plan=planImportSuggestions(this.visibleImports(),store.ledger,this.ledgerID);
    if(!plan.bills.length||!plan.options.length)throw new Error('本页没有可用的分类关键词或内置分类，请手动修正');
    const raw=await this.cloud.text(plan.prompt,this.cloudConfig(),'仅发送本页已勾选且未分类的 '+plan.bills.length+' 笔收支方向、商户和备注及原分类中匹配到的内置关键词、可选内置分类。不发送原文、金额、日期、账号或订单号。');
    if(this.page!=='核对导入'||store!==this.store||scope!==this.currentImportScope()||revision!==this.importRevision||page!==this.importPage||!this.importParsed)throw new Error('预览已变更，本次建议已丢弃');
    const suggestions=parseImportSuggestions(raw,plan);
    if(!suggestions.every((s:ImportSuggestion)=>this.visibleImports().some((i:ImportPreviewRow)=>suggestionCurrent(s,i,store.ledger,this.ledgerID))))throw new Error('账单或分类已变更，请重新核对');
    this.importSuggestions=suggestions;this.importRevision++;
    this.toast(suggestions.length?'请在对应行逐笔核对分类建议':'未获得确定的分类建议，原预览已保留');
  });}
  acceptImportSuggestion(item:ImportPreviewRow):void {
    try{
      const s=this.importSuggestionFor(item);
      if(this.busy||!this.importParsed||!s||!this.visibleImports().some((i:ImportPreviewRow)=>suggestionCurrent(s,i,this.store.ledger,this.ledgerID)))throw new Error('建议已失效，请重新核对');
      const next=repairImport(this.importParsed,s.index,{'category':s.path});
      const mapped=this.importMappings[categoryMappingKey(next.rows[s.index])];
      if(mapped&&mapped!==s.categoryID)throw new Error('已有分类映射与建议冲突，请手动核对');
      const remaining=this.importSuggestions.filter((other:ImportSuggestion)=>other.index!==s.index);
      this.importParsed=next;this.rebuildImport();
      this.importSuggestions=remaining.filter((other:ImportSuggestion)=>this.visibleImports().some((i:ImportPreviewRow)=>suggestionCurrent(other,i,this.store.ledger,this.ledgerID)));
      this.toast('已采用这一笔的分类，确认导入后才会入账');
    }catch(e){this.toast((e as Error).message);}
  }
  async aiImport():Promise<void>{await this.run(async()=>{if(!this.importParsed)throw new Error('请先选择文件');const table=this.importParsed.table;const prompt=importFieldPrompt(table);const result=await this.cloud.text(prompt,this.cloudConfig(),'将当前文件的表头及前五行的值类型发送到下列接口，不发送原单元格；金额、日期仍从本机原文件解析。');this.importParsed=applyImportAI(this.importParsed,result);this.rebuildImport();this.toast('AI 列匹配已完成，请核对后导入');});}
  async commitImports():Promise<void>{const revision=this.importRevision;if(this.importScope!==this.currentImportScope()){this.toast('账本已变更，请重新选择文件');return;}if(!this.selectedImport()){this.toast('请先选择有效账单');return;}const result=await this.protectedDialog({title:'导入 '+this.selectedImport()+' 笔账单？',message:importReviewMessage(this.importItems,this.displayLedger.name('account',this.importAccount),this.preserveImportCategories),buttons:[{text:'再核对',color:'#697382'},{text:'确认导入',color:'#2864CA'}]});if(result.index!==1)return;await this.run(async()=>{if(revision!==this.importRevision||this.importScope!==this.currentImportScope()||this.page!=='核对导入')throw new Error('预览已变更，请重新核对');let count=0;let written:number[]=[];await this.store.update((l:Ledger)=>{if(!this.importBatchID)this.importBatchID=util.generateRandomUUID(true);const saved=commitImportWithHistory(l,this.importItems,this.ledgerID,this.importBatchID,this.importParsed?.sourceName||'账单文件',()=>util.generateRandomUUID(true),Date.now(),this.preserveImportCategories);count=saved.added;written=saved.writtenIndices;});if(count>0&&this.importRemember&&this.importParsed&&this.uiPrefs){try{const key='import-learning-'+this.dataNamespace();const old=readImportMemory(await this.uiPrefs.get(key,'[]') as string);const next=learnCommittedImport(this.importParsed,this.ledgerID,this.importItems,written,old,this.pro.allows('import_templates'));await this.uiPrefs.put(key,JSON.stringify(next));await this.uiPrefs.flush();}catch{this.toast('账单已保存，但本次字段记忆未保存');}}this.importBatchID='';this.importResult='已导入 '+count+' 笔，已取消勾选。可到导入历史查看明细与撤销。';this.refresh();this.rebuildImport(true);diagnostics.record('import_save','ok',0,count);this.toast(this.importResult);});}

  filteredTotalsLabel():string {
    try{
      const list=this.historyResult().rows,totals=this.displayLedger.totals(list);
      if(!totals.count)return '仅含账户划转，不计入收支';
      return '净支出 ¥'+moneyText(totals.expense)+' · 收入 ¥'+moneyText(totals.income)+(list.length>totals.count?'（不含划转）':'');
    }catch(_){return '请核对金额后查看收支';}
  }
  async exportBills(filtered:boolean=false):Promise<void>{await this.run(async()=>{
    const book=this.ledgerID,l=this.displayLedger;
    const rows=filtered?this.historyResult().rows:this.rows.filter((r:LedgerRecord)=>str(r,'ledger_id')===book);
    if(!rows.length||(filtered&&this.historyResult().error))throw new Error('暂无可导出的流水');
    const file=exportCSV(l,book,rows.map((r:LedgerRecord)=>r.entity_id));
    if(await exportText(this.context(),(filtered?'归账筛选-':'归账流水-')+dateText(Date.now()).slice(0,10)+'.csv',file))this.toast('已导出 '+rows.length+' 笔');
  });}
  async exportJSON():Promise<void>{await this.run(async()=>{
    const ledger=this.displayLedger,book=this.ledgerID;
    if(ledger.transactions().some((r:LedgerRecord)=>str(r,'ledger_id')===book&&ledger.isRefund(r))){
      const choice=await this.protectedDialog({title:'通用 JSON 不保留退款关联',message:'在其他账本导入后，退款会显示为普通收入。若要保留关联，请改用完整备份或 NAS 同步。',buttons:[{text:'取消',color:'#697382'},{text:'仍然导出',color:'#2868D8'}]});
      if(choice.index!==1||book!==this.ledgerID||ledger!==this.displayLedger)return;
    }
    const file=exportTransfer(ledger,book);
    if(await exportText(this.context(),'归账流水-'+Date.now()+'.json',file))this.toast('当前账本流水已导出，可在安卓或鸿蒙核对导入');
  });}
  async exportBackup():Promise<void>{await this.run(async()=>{if(await exportText(this.context(),'归账备份-'+dateText(Date.now()).slice(0,10)+'.json',backup(this.displayLedger)))this.toast('备份已保存，不含云端密钥');});}
  async importBackup():Promise<void>{await this.run(async()=>{if(this.activeFamilyID)throw new Error('请先切回个人账本恢复备份，避免把个人历史分享给家庭');const files=await new picker.DocumentViewPicker(this.context()).select({maxSelectNumber:1,fileSuffixFilters:['归账备份|.json']});if(!files.length)return;const text=decodeBillText(await readBillBytes(files[0]));
    const original=this.store.ledger,preview=original.clone();
    restoreBackup(preview,text);
    const before=original.transactions().length,after=preview.transactions().length;
    const changed=preview.state.pending.length-original.state.pending.length;
    if(!changed&&original.state.local_history===preview.state.local_history){this.toast('备份与当前内容一致，无需恢复');return;}
    const result=await this.protectedDialog({title:'合并这份备份？',message:'个人空间有效流水 '+before+' → '+after+' 笔，预计新增 '+changed+' 项待同步改动。合并包含删除标记，确认后请核对再同步 NAS。',buttons:[{text:'取消',color:'#697382'},{text:'合并恢复',color:'#2864CA'}]});if(result.index!==1)return;if(this.store.ledger!==original)throw new Error('账本已更新，请重新核对备份');await this.store.update((l:Ledger)=>restoreBackup(l,text));this.toast('备份已合并');});}
  learningList():MerchantHistory[]{
    if(this.learningRevision<0||!this.uiPrefs)return [];
    try{return learningRows(this.displayLedger,this.ledgerID,this.savedControls(),this.learningQuery);}catch{return [];}
  }
  async toggleLearningRow(r:MerchantHistory):Promise<void>{
    await this.run(async()=>{
      const prefs=this.uiPrefs;
      if(!prefs||this.page!=='分类规则'||r.ledger!==this.ledgerID)throw new Error('账本已变化，请重新选择');
      const next=toggleMerchantLearning(this.store.ledger,this.ledgerID,this.savedControls(),r);
      await prefs.put(this.learningKey(),JSON.stringify(next));
      await prefs.flush();
      this.learningRevision++;
      this.toast(r.enabled?'已停用该商户学习，保留历史账单':this.learningEnabled?'已启用该商户学习':'已启用该商户，请打开上方学习总开关');
    });
  }
  async relearnMerchant(r:MerchantHistory):Promise<void>{
    await this.run(async()=>{
      const store=this.store,key=this.learningKey(),version=store.ledger.state.clock;
      const result=await this.protectedDialog({
        title:'重新学习这个商户？',message:r.merchant+' · '+(r.direction==='INCOME'?'收入':'支出')+'\n本机将忽略当前账本的 '+r.count+' 笔旧样本，从新账单开始学习。保留原账单、分类和规则。',
        buttons:[{text:'取消',color:'#697382'},{text:'重新学习',color:'#C9482F'}]
      });
      if(result.index!==1)return;
      if(!this.uiPrefs||store!==this.store||key!==this.learningKey()||version!==store.ledger.state.clock||this.page!=='分类规则')throw new Error('账本已变化，请重新选择');
      const before=this.savedControls(),next=resetLearning(store.ledger,this.ledgerID,before,r);
      await this.uiPrefs.put(key,JSON.stringify(next));
      await this.uiPrefs.flush();
      this.learningRevision++;this.toast('已从新账单开始学习');
    });
  }
  ruleDraft(r?:Rule):void{
    this.ruleID=r?.id||'';this.rulePrevious=r?JSON.stringify(r):'';this.ruleSpace=this.store.storageNamespace;
    this.rulePatternKind=r?.kind||'MERCHANT_EXACT';
    const c:Condition[]=r?(conditions(r)||[]):[];
    const m=c.find((v:Condition)=>v.field==='MERCHANT');
    this.ruleMerchant=m?.value||'';this.ruleExact=m?.op!=='CONTAINS';
    this.ruleProduct=c.find((v:Condition)=>v.field==='PRODUCT')?.value||'';
    this.ruleAccount=c.find((v:Condition)=>v.field==='ACCOUNT')?.value||'';
    this.ruleCategoryID=r?.categoryId||'';
    const cat=this.displayLedger.find('category',this.ruleCategoryID);
    this.ruleDirection=cat?str(cat,'kind'):'EXPENSE';
  }
  ruleKindText(kind:string):string{return kind==='MERCHANT_EXACT'?'商户完全一致':kind==='MERCHANT'?'商户包含':kind==='KEYWORD'?'商品包含':'组合规则';}
  ruleFromEditor():Rule {
    const oldRule:Rule|undefined=this.rulePrevious?JSON.parse(this.rulePrevious) as Rule:undefined;
    if(oldRule&&(this.ruleSpace!==this.store.storageNamespace||oldRule.ledgerId!==this.ledgerID))throw new Error('已切换账本，请取消编辑后重新选择');
    const kind=this.rulePatternKind;
    let pattern=kind==='KEYWORD'?this.ruleProduct.trim():this.ruleMerchant.trim();
    if(kind==='COMPOSITE'){
      if(oldRule?.kind!=='COMPOSITE')this.pro.require('composite_rules');
      const c:Condition[]=[];
      if(this.ruleMerchant.trim())c.push({field:'MERCHANT',op:this.ruleExact?'EXACT':'CONTAINS',value:this.ruleMerchant.trim()});
      if(this.ruleProduct.trim())c.push({field:'PRODUCT',op:'CONTAINS',value:this.ruleProduct.trim()});
      if(this.ruleAccount)c.push({field:'ACCOUNT',op:'EXACT',value:this.ruleAccount});
      c.push({field:'DIRECTION',op:'EXACT',value:this.ruleDirection});pattern=encodeConditions(c);
    }
    const cat=this.store.ledger.find('category',this.ruleCategoryID);
    if(!cat||str(cat,'kind')!==this.ruleDirection)throw new Error('请选择对应方向的分类');
    const r:Rule={id:this.ruleID||util.generateRandomUUID(true),ledgerId:this.ledgerID,kind:kind,pattern:pattern,categoryId:this.ruleCategoryID,createdAt:oldRule?oldRule.createdAt:Date.now(),enabled:oldRule?oldRule.enabled:true};
    return r;
  }
  async showRuleSample():Promise<void> {
    await this.run(async()=>{
      const r=this.ruleFromEditor(),sample:RulePreview=previewRule(this.displayLedger,r);
      const others=sample.total-sample.effective-sample.conflicts;
      const lines=sample.examples.map((t:LedgerRecord)=>this.recoveryTitle(t)+'\n'+dateText(num(t,'occurred_at')).slice(0,10)+' · '+this.categoryLabel(str(t,'category_id')));
      const intro='启用后建议归入「'+this.categoryLabel(r.categoryId)+'」'+sample.effective+' 笔，其中 '+sample.unchanged+' 笔已归入此类。';
      await this.protectedDialog({
        title:'历史匹配 '+sample.total+' 笔',message:intro+(others?'\n更具体的规则优先 '+others+' 笔。':'')+(sample.conflicts?'\n有 '+sample.conflicts+' 笔规则冲突，需核对。':'')+
          (lines.length?'\n\n最近匹配 · 当前分类\n'+lines.join('\n'):'')+'\n\n仅按本账本已保存的商户、备注及账户试算，历史账单不会改变。',
        buttons:[{text:'知道了',color:'#2868D8'}]});
    });
  }
  async updateRuleStatus(r:Rule,remove:boolean):Promise<void>{
    await this.run(async()=>{
      const store=this.store,book=this.ledgerID;
      if(remove){
        const res=await this.protectedDialog({title:'删除这条分类规则？',message:this.ruleDescription(r)+' → '+this.categoryLabel(r.categoryId)+'\n已有账单的分类不变。',buttons:[{text:'取消',color:'#697382'},{text:'确认删除',color:'#C9482F'}]});
        if(res.index!==1)return;
      }
      if(book!==this.ledgerID||this.store!==store||this.page!=='分类规则')throw new Error('请重新选择规则');
      await store.update((l:Ledger)=>changeRule(l,book,r,remove));
      if(this.ruleID===r.id)this.ruleDraft();
    });
  }
  async commitRule():Promise<void>{await this.run(async()=>{
    const r=this.ruleFromEditor(),previous=this.rulePrevious;
    await this.store.update((l:Ledger)=>editRule(l,r,previous));this.ruleDraft();this.toast('分类规则已保存');
  });}
  private async testCloudEndpoint(vision:boolean):Promise<void> {
    await this.run(async()=>{
      this.cloudInfo='';
      this.cloudInfo=await this.cloud.probe(this.cloudConfig(),vision);
    });
  }
  @Builder cloudPage(){
    this.header('大模型识别',true)
    Column({space:16}){this.input({label:'API 接入点',value:this.cloudURL,change:(v:string)=>{this.cloudURL=v;this.cloudInfo='';}});this.input({label:'模型名称',value:this.cloudModel,change:(v:string)=>{this.cloudModel=v;this.cloudInfo='';}});Column({space:8}){Text('API Key').fontSize(13).fontColor($r('app.color.faint'));TextInput({text:this.cloudKey,placeholder:'仅保存在本机安全存储'}).type(InputType.Password).height(48).backgroundColor($r('app.color.field')).borderRadius(14).onChange((v:string)=>{this.cloudKey=v;this.cloudInfo='';})}.width('100%').alignItems(HorizontalAlign.Start);Row(){Text('截图仅使用云端模型').layoutWeight(1);Toggle({type:ToggleType.Switch,isOn:this.cloudOnly}).selectedColor($r('app.color.brand')).onChange((v:boolean)=>{this.cloudOnly=v;if(v)quickCapture.stop().catch(()=>{});})}
 this.hint('关闭后优先端侧识别，也可在核对页主动改用云端。支持兼容的 Chat Completions、Responses、Claude 与 Gemini 接口；模型需具备图片能力。每次发送前会显示目标接口供你确认。');if(this.cloudInfo){this.hint(this.cloudInfo)}
 this.hint('测试使用当前填写的配置。点选并确认后仅发送固定文字或本机生成的测试图，不读取真实账单，可能消耗接口额度。')
 Row({space:10}){
   Button('测试连接').id('cloud.test.text').quietButton().layoutWeight(1).enabled(!this.busy).onClick(()=>this.testCloudEndpoint(false))
   Button('测试识图').id('cloud.test.image').quietButton().layoutWeight(1).enabled(!this.busy).onClick(()=>this.testCloudEndpoint(true))
 }.width('100%')
 Button('保存配置').actionButton().width('100%').enabled(!this.busy).onClick(()=>this.saveCloudSettings());Button('清除云端配置').quietButton().width('100%').onClick(()=>this.run(async()=>{await this.cloudSettings.clearCloud();this.cloudURL='';this.cloudModel='';this.cloudKey='';this.cloudOnly=false;this.cloudInfo='配置已清除';}));}.glassPanel()
  }
  @Builder importHome(){
    this.header('智能导入',true)
    Column({space:16}){Text('让旧账本继续好用').fontSize(23).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'));this.hint('支持归账流水 JSON、CSV、TSV、XLSX、XLS 和文字版银行 PDF。选择文件后先核对金额、时间和分类，发现错误可以逐行修改。');this.accountPicker('未匹配账户时使用',this.importAccount,(v:string)=>{this.importAccount=v;this.rebuildImport();});Button('选择账单文件').actionButton().width('100%').enabled(!this.busy).onClick(()=>this.chooseImport());if(this.importParsed&&this.importScope===this.currentImportScope()){Button('继续核对当前文件').quietButton().width('100%').onClick(()=>this.navigate('核对导入'))}
 this.hint('内置算法可离线使用。可选 AI 列匹配仅接收表头与值类型，分类建议仅使用内置关键词和分类。每次发送都需确认。')}.glassPanel()
  }
  @Builder importReview(){
    this.header('核对导入',true)
    Column({space:12}){
      Text(this.importItems.length+' 行 · 已选 '+this.selectedImport()+' 笔').fontSize(20).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
      Text(importTotals(importCounts(this.importItems))).fontSize(16).fontColor($r('app.color.brand'))
      Text(this.importParsed?.profile||'').fontSize(13).fontColor($r('app.color.soft'))
      ForEach(this.importParsed?.checks||[],(check:string)=>{this.hint(check)},(check:string)=>check)
      if(this.importRiskText()){Text(this.importRiskText()).fontSize(14).lineHeight(21).fontColor($r('app.color.soft'))}
      if(this.importResult){this.hint(this.importResult)}
      if(originalCategoryText(this.importItems)){
        Row({space:12}){
          Text('保留所选账单的原分类').fontSize(15).fontColor($r('app.color.ink')).layoutWeight(1)
          Toggle({type:ToggleType.Switch,isOn:this.preserveImportCategories}).id('import-preserve').selectedColor($r('app.color.brand'))
            .enabled(!this.busy).onChange((v:boolean)=>{this.preserveImportCategories=v;this.importRevision++;this.importSuggestions=[];})
        }
        Text(originalCategoryText(this.importItems)+'。开启后仅在导入时补建缺失的分类，撤销导入会保留新分类。')
          .fontSize(13).lineHeight(20).fontColor($r('app.color.soft'))
      }
      Row({space:8}){
        Button('只选新账单').id('import-new').quietButton().layoutWeight(1).onClick(()=>this.selectImportAll(true))
        Button('取消全选').id('import-none').quietButton().layoutWeight(1).onClick(()=>this.selectImportAll(false))
      }
      Row({space:8}){
        Button('分类映射').quietButton().layoutWeight(1).onClick(()=>this.navigate('分类映射'))
        if(!this.importParsed?.table.transferJSON){Button('列匹配').quietButton().layoutWeight(1).onClick(()=>this.navigate('导入列匹配'))}
      }
      Row({space:8}){
        Text(this.proEnabled?'记住字段与分类匹配':'记住分类匹配').layoutWeight(1).fontSize(14).fontColor($r('app.color.ink'))
        Toggle({type:ToggleType.Switch,isOn:this.importRemember}).selectedColor($r('app.color.brand')).onChange((v:boolean)=>this.importRemember=v)
      }
      Button('确认导入 '+this.selectedImport()+' 笔').id('import-confirm').actionButton().width('100%').enabled(!this.busy&&this.selectedImport()>0).onClick(()=>this.commitImports())
    }.glassPanel().alignItems(HorizontalAlign.Start)
    Row({space:10}){
      Select(this.importViewOptions()).id('import-status').optionField().selected(IMPORT_VIEWS.indexOf(this.importView))
        .value(this.importView+' · '+this.filteredImports().length+' 行').onSelect((n:number)=>this.changeImportPage(0,IMPORT_VIEWS[n]))
      Text('筛选仅改变显示范围').layoutWeight(1).textAlign(TextAlign.End).fontSize(13).fontColor($r('app.color.soft'))
    }.width('100%').margin({top:16})
    if(!this.filteredImports().length){this.hint('没有符合条件的行，可切回全部查看')}
    if(this.visibleImports().some((i:ImportPreviewRow)=>suggestionEligible(i))){
      Button('AI 辅助分类').id('import-ai-suggest').quietButton().width('100%').margin({top:14}).enabled(!this.busy).onClick(()=>this.suggestImportCategories())
      this.hint(this.importSuggestions.length?'本批有 '+this.importSuggestions.length+' 条建议，请在下方逐笔核对。未采用的建议不会写入。':'仅分析本页已勾选、可导入且有关键词的未分类账单，每次最多 20 笔。')
    }
    ForEach(this.visibleImports(),(i:ImportPreviewRow)=>{
      Column({space:9}){
        Row({space:6}){
          Checkbox().id('import-select-'+i.row.index).select(i.selected).enabled(!this.busy&&importPickable(i)).onChange((v:boolean)=>this.toggleImport(i,v))
          Text(i.row.merchant||'待核对').fontSize(16).maxLines(2).textOverflow({overflow:TextOverflow.Ellipsis}).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1)
          Text(this.importDirectionText(i)+(i.row.amountMinor?' ¥'+moneyText(i.row.amountMinor):'')).fontSize(15).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
        }
        Text('第 '+i.row.sourceRow+' 行 · '+(i.row.occurredAt?dateText(i.row.occurredAt):'日期待修正')).fontSize(13).fontColor($r('app.color.soft'))
        if(!i.restoreRow&&!i.row.ignored){
          Text(this.importAccountText(i)).fontSize(14).fontColor($r('app.color.ink'))
          if(i.classification.reason&&i.row.direction!=='TRANSFER'&&!i.errors.length&&!i.exactDuplicate){
            Text('分类依据 · '+i.classification.reason).fontSize(13).fontColor($r('app.color.soft'))
            if(!i.categoryID&&i.classification.candidates.length){Text('候选 · '+i.classification.candidates.slice(0,3).join('、')).fontSize(13).fontColor($r('app.color.soft'))}
          }
        }
        if(i.errors.length){Text(i.errors.join('；')).fontSize(13).fontColor($r('app.color.expense'))}
        if(i.warnings.length){Text(this.importWarnings(i)).fontSize(13).fontColor($r('app.color.soft'))}
        if(i.duplicateReason){Text(i.duplicateReason).fontSize(13).fontColor($r('app.color.brand'))}
        if(i.duplicateID||i.restoreRow){Text(this.originalImportText(i)).fontSize(13).lineHeight(20).fontColor($r('app.color.ink'))}
        if(this.importSuggestionFor(i)){
          Row({space:8}){
            Text('AI 建议 · '+(this.importSuggestionFor(i)?.path||'')).layoutWeight(1).fontSize(14).fontColor($r('app.color.brand'))
            Button('采用此笔').id('import-ai-accept-'+i.row.index).quietButton().enabled(!this.busy).onClick(()=>this.acceptImportSuggestion(i))
          }
        }
        Row(){
          if(!i.restoreRow){Button('修正 / 详情').quietButton().height(42).onClick(()=>this.beginRepair(i))}
          Blank()
          if(i.selectable&&i.restoreRow&&!i.allowRestore){Button('恢复原账单').id('import-restore-'+i.row.index).quietButton().height(42).onClick(()=>this.confirmImportException(i))}
          else if(i.selectable&&i.duplicateID&&!i.exactDuplicate&&!i.allowDuplicate){Button('不是同一笔').quietButton().height(42).onClick(()=>this.confirmImportException(i))}
          else if(i.allowRestore||i.allowDuplicate){Text(i.allowRestore?'已选恢复':'已确认另一笔').fontSize(13).fontColor($r('app.color.brand'))}
        }
      }.glassPanel().margin({top:12}).alignItems(HorizontalAlign.Start)
    },(i:ImportPreviewRow)=>String(i.row.index)+'-'+this.importRevision)
    if(this.filteredImports().length>40){
      Row(){
        Button('上一页').quietButton().enabled(this.importPage>0).onClick(()=>this.changeImportPage(this.importPage-1,this.importView))
        Blank()
        Text((this.importPage+1)+' / '+Math.ceil(this.filteredImports().length/40)).fontColor($r('app.color.ink'))
        Blank()
        Button('下一页').quietButton().enabled((this.importPage+1)*40<this.filteredImports().length).onClick(()=>this.changeImportPage(this.importPage+1,this.importView))
      }.margin({top:16}).width('100%')
    }
  }
  repairAccountSuggestions():string{const row=this.importParsed?.rows.find((r)=>r.index===this.importIndex);const names=importAccountCandidates(row?.account||'',this.availableAccounts().map((a:LedgerRecord)=>str(a,'name')));return names.length?'可能匹配的账户：'+names.join('、')+'，请手动核对选择':'';}
  @Builder importRepair(){
    this.header('修正账单',true)
    Column({space:16}){if(this.importParsed?.table.source==='BILL_BANK_TABLE'){Text('交易性质').fontSize(13).fontColor($r('app.color.soft')).width('100%').textAlign(TextAlign.Start);Select([{value:'待核对'},{value:'普通收支（已核对）'},{value:'账户划转'},{value:'不计收支'}]).id('import-nature').optionField().selected(['','NORMAL','TRANSFER','IGNORE'].indexOf(this.repairNature)).onSelect((i:number)=>{this.repairNature=['','NORMAL','TRANSFER','IGNORE'][i];if(i===2)this.repairDirection='TRANSFER';}).width('100%');this.hint('还款、划转和退款需要你核对；退款不会自动抵扣原消费。')}this.input({label:'交易时间',value:this.repairTime,change:(v:string)=>this.repairTime=v});this.input({label:'金额（元）',value:this.repairAmount,change:(v:string)=>this.repairAmount=v});this.input({label:'商户 / 名称',value:this.repairMerchant,change:(v:string)=>this.repairMerchant=v});this.input({label:'备注',value:this.repairNote,change:(v:string)=>this.repairNote=v});Select([{value:'支出'},{value:'收入'},{value:'转账'}]).optionField().value(this.repairDirection==='INCOME'?'收入':this.repairDirection==='TRANSFER'?'转账':'支出').onSelect((i:number)=>{this.repairDirection=['EXPENSE','INCOME','TRANSFER'][i];if(this.importParsed?.table.source==='BILL_BANK_TABLE'){if(i===2)this.repairNature='TRANSFER';else if(this.repairNature==='TRANSFER')this.repairNature='';}this.repairCategory='';this.repairCategoryChanged=true;}).width('100%');this.accountPicker('账户',this.repairAccount,(v:string)=>this.repairAccount=v);this.hint(this.repairAccountSuggestions());if(this.repairDirection==='TRANSFER'){this.accountPicker('转入账户',this.repairToAccount,(v:string)=>this.repairToAccount=v);}
      Button('分类 · '+this.categoryLabel(this.repairCategory)).quietButton().width('100%').onClick(()=>this.chooseCategory('导入行修正',this.repairDirection)).enabled(this.repairDirection!=='TRANSFER');this.hint(this.importParsed?.rows.find((r)=>r.index===this.importIndex)?.raw.join(' | ')||'');Button('重新核验此行').actionButton().width('100%').onClick(()=>this.saveRepair())}.glassPanel()
  }
  @Builder importMapping(){this.header('分类映射',true);this.hint('按原分类和收支方向对应到归账分类。已存在和待恢复的原账单保留原分类。');Column(){ForEach(this.mappingKeys(),(key:string)=>{this.settingsRow(this.mappingLabel(key),this.importMappings[key]?this.categoryLabel(this.importMappings[key]):'选择目标分类','category',()=>{this.mappingSource=key;const item=this.importItems.find((i:ImportPreviewRow)=>categoryMappingKey(i.row)===key);this.chooseCategory('分类映射',item?.row.direction||'EXPENSE');});},(key:string)=>key)}.glassPanel();}
  @Builder importColumns(){this.header('列匹配',true);this.hint('更改列映射会重新解析整个文件，请随后重新核对人工修正项。可选 AI 只接收表头和前五行值类型，不发送原单元格。');Column({space:16}){ForEach(IMPORT_FIELDS,(field:string,index:number)=>{Text(IMPORT_FIELD_LABELS[index]).fontSize(13).fontColor($r('app.color.soft'));Select(this.columnOptions()).optionField().selected((this.importParsed?.table.mapping[field]??-1)+1).onSelect((i:number)=>this.setColumn(field,i)).width('100%');},(field:string)=>field);Button('用 AI 辅助匹配缺失列').quietButton().width('100%').enabled(!this.busy).onClick(()=>this.aiImport())}.glassPanel();}
  @Builder holdingsReview(){
    this.header('持仓截图核对',true)
    Column({space:16}){this.accountPicker('投资账户',this.investmentAccount,(v:string)=>this.investmentAccount=v,true);this.input({label:'持仓校准时间',value:this.holdingAt,change:(v:string)=>this.holdingAt=v});if(this.holdingRows.some(h=>!!h.currentPrice&&h.importable!==false)){
 this.input({label:'截图报价日期 YYYY-MM-DD（选填）',controlID:'holding-price-date',value:this.openingPriceDate,change:(v:string)=>this.openingPriceDate=v})
 this.hint('同日截图可填日期，使用现价显示参考盈亏。不同日期请分开导入或留空。已有报价或跨账户持有时保留原状。')
 }
 this.hint('请核对实际持仓、证券代码、市场与成本。名称或代码不确定时需手动确认；不会用现价反推成本。');if(this.holdingError){this.hint(this.holdingError)}
 Button('改用云端识别此图').quietButton().width('100%').enabled(!this.busy).onClick(()=>this.holdingScreenshot(true));}.glassPanel()
    ForEach(this.holdingRows,(h:HoldingCandidate,index:number)=>{Column({space:14}){Row(){Checkbox().id('holding-select-'+index).enabled(!this.busy&&h.importable!==false).select(this.holdingSelected.includes(index)).onChange((v:boolean)=>this.holdingSelected=v?this.holdingSelected.concat([index]):this.holdingSelected.filter((i:number)=>i!==index));Text(h.importable===false?'已清仓 · '+h.name:'持仓 '+(index+1)).fontSize(17).fontWeight(FontWeight.Medium)}
 if(h.importable===false){this.hint('实际持仓为零，不导入此项')}else{
 this.input({label:'证券 / 基金名称',value:h.name,change:(v:string)=>this.updateHolding(index,'name',v)});this.input({label:'六位证券 / 基金代码',controlID:'holding-code-'+index,value:h.code,change:(v:string)=>this.updateHolding(index,'code',v)});if(!h.market||h.market==='FUND'){Button('匹配名称与代码').quietButton().width('100%').onClick(()=>this.run(async()=>this.matchHoldings()));}this.hint(this.holdingMatches[index]?.message||'请核对名称');ForEach(this.holdingMatches[index]?.choices||[],(e:FundEntry)=>{Button(e.code+' '+e.name).quietButton().fontSize(12).width('100%').onClick(()=>this.selectFund(index,e));},(e:FundEntry)=>e.code);if(h.market&&h.market!=='FUND'){Button('联网查询证券代码').quietButton().width('100%').onClick(()=>this.matchExchangeHolding(index));ForEach(this.exchangeChoices[index]||[],(e:ExchangeEntry)=>{Button(e.market+':'+e.code+' '+e.name).quietButton().width('100%').id('holding-candidate-'+index+'-'+e.code).onClick(()=>this.selectExchangeHolding(index,e))},(e:ExchangeEntry)=>e.market+e.code);Select([{value:'请选择沪深市场'},{value:'沪市'},{value:'深市'}]).id('holding-market-'+index).optionField().value(h.market==='SH'?'沪市':h.market==='SZ'?'深市':'请选择沪深市场').onSelect((i:number)=>this.updateHolding(index,'market',['EXCHANGE','SH','SZ'][i])).width('100%');if(h.availableQuantity){this.hint('截图可用 '+h.availableQuantity+'，实际持仓 '+h.quantity+'，采用实际持仓');}if(h.currentPrice){this.hint('截图现价 '+h.currentPrice+'，不会作为成本');}}if(h.marketValueMinor!==null){this.hint('截图持仓市值 ¥'+moneyText(h.marketValueMinor));}if(h.profitMinor!==null){this.hint('截图持仓盈亏 ¥'+moneyText(h.profitMinor));}this.input({label:'实际持仓股数 / 份额',value:h.quantity,change:(v:string)=>this.updateHolding(index,'quantity',v)});this.input({label:'持仓总成本（元）',value:this.holdingCosts[index]||'',change:(v:string)=>this.updateHolding(index,'cost',v)});this.hint(h.basis+'；'+h.warnings.join('；'));this.hint('费用只计入期初成本，不扣现金。券商盈亏口径已包含差额。');Select([{value:'请选择成本口径'},{value:'保留填写成本'},{value:'采用券商盈亏口径（不另加费用）'}]).id('holding-cost-'+index).optionField().width('100%').value(this.holdingCostChoices[index]==='KEEP'?'保留填写成本':this.holdingCostChoices[index]==='BROKER'?'采用券商盈亏口径（不另加费用）':'请选择成本口径').selected(['','KEEP','BROKER'].indexOf(this.holdingCostChoices[index]||'')).onSelect((i:number)=>{if(i>=0&&i<=2)this.chooseHoldingCost(index,['','KEEP','BROKER'][i]);});
 if(this.holdingCostChoices[index]==='KEEP'){this.input({label:'另加尚未包含的费用（元）',controlID:'holding-fee-'+index,value:this.holdingFeeInputs[index],change:(v:string)=>{this.holdingFeeInputs[index]=v;this.holdingFeeInputs=this.holdingFeeInputs.slice();}});}
  Text(costPreview(this.holdingRows[index],this.holdingCostChoices[index],this.holdingFeeInputs[index])).id('holding-result-'+index).fontSize(15).lineHeight(24).fontWeight(FontWeight.Medium).width('100%')

 }}.glassPanel().margin({top:14})},(_h:HoldingCandidate,index:number)=>String(index)+'-'+this.holdingRevision)
    Text('已选 '+this.holdingSelected.length+' 项；数量、代码和成本口径需核对完成').fontSize(13).fontColor($r('app.color.soft')).margin({top:14})
    Button('记录已核对持仓').actionButton().width('100%').margin({top:16}).enabled(!this.busy&&this.holdingReadyForUI(this.holdingRows,this.holdingSelected,this.holdingCostChoices,this.holdingFeeInputs)).onClick(()=>this.commitHoldings())
  }
  @Builder rulePage(){
    this.header('分类规则',true)
    Column({space:14}){Row(){Text('近期人工纠错学习').layoutWeight(1);Toggle({type:ToggleType.Switch,isOn:this.learningEnabled}).selectedColor($r('app.color.brand')).onChange((v:boolean)=>{this.learningEnabled=v;this.uiPrefs?.put('learning-enabled',v).then(()=>this.uiPrefs?.flush());})}
 this.hint('同一商户最近三笔人工归类一致后优先采用。平台名不会当成商户习惯；规则冲突或信息不足时提供候选。')}.glassPanel()
    this.section(this.ruleID?'编辑分类规则':'新增分类规则','新建组合规则需 Pro，所有条件同时满足才生效')
    Column({space:14}){
      Select([{value:'商户完全一致'},{value:'商户包含'},{value:'商品包含'},{value:'组合规则'}]).optionField().value(this.ruleKindText(this.rulePatternKind)).onSelect((i:number)=>{this.rulePatternKind=['MERCHANT_EXACT','MERCHANT','KEYWORD','COMPOSITE'][i];}).width('100%')
      if(this.rulePatternKind!=='KEYWORD'){this.input({label:this.rulePatternKind==='COMPOSITE'?'商户条件（可留空）':'商户名称',value:this.ruleMerchant,change:(v:string)=>this.ruleMerchant=v})}
      if(this.rulePatternKind==='COMPOSITE'){Row(){Text('商户名称完全一致').layoutWeight(1);Toggle({type:ToggleType.Switch,isOn:this.ruleExact}).onChange((v:boolean)=>this.ruleExact=v)}}
      if(this.rulePatternKind==='COMPOSITE'||this.rulePatternKind==='KEYWORD'){this.input({label:this.rulePatternKind==='COMPOSITE'?'商品 / 备注包含（可留空）':'商品 / 备注包含',value:this.ruleProduct,change:(v:string)=>this.ruleProduct=v})}
      if(this.rulePatternKind==='COMPOSITE'){Select(this.ruleAccountOptions()).optionField().value(this.displayLedger.name('account',this.ruleAccount)||'任意账户').onSelect((i:number)=>this.ruleAccount=i===0?'':this.availableAccounts()[i-1].entity_id).width('100%')}
      Select([{value:'支出'},{value:'收入'}]).optionField().value(this.ruleDirection==='INCOME'?'收入':'支出').onSelect((i:number)=>{this.ruleDirection=i===1?'INCOME':'EXPENSE';this.ruleCategoryID='';}).width('100%');Button('归为 · '+this.categoryLabel(this.ruleCategoryID)).quietButton().width('100%').onClick(()=>this.chooseCategory('分类规则',this.ruleDirection))
      Button('预览匹配账单').id('rule-preview').quietButton().width('100%').enabled(!this.busy).onClick(()=>this.showRuleSample())
      Button(this.rulePatternKind==='COMPOSITE'?'保存组合规则':'保存规则').actionButton().width('100%').enabled(!this.busy).onClick(()=>this.commitRule())
      if(this.ruleID){Button('取消编辑').quietButton().width('100%').onClick(()=>this.ruleDraft())}
    }.glassPanel()
    this.section('已保存规则')
    ForEach(rules(this.displayLedger,this.ledgerID),(r:Rule)=>{Column({space:10}){Text(this.categoryLabel(r.categoryId)).fontSize(17).fontWeight(FontWeight.Medium);Text(this.ruleKindText(r.kind)+' · '+this.ruleDescription(r)).fontSize(13).fontColor($r('app.color.soft'));Row(){Text(r.enabled?'已启用':'已停用').layoutWeight(1);Toggle({type:ToggleType.Switch,isOn:r.enabled}).onChange((v:boolean)=>{if(v!==r.enabled)this.updateRuleStatus(r,false);});Button('编辑').quietButton().onClick(()=>{this.ruleDraft(r);this.ruleScroll.scrollEdge(Edge.Top);});Button('删除').quietButton().onClick(()=>this.updateRuleStatus(r,true));}}.glassPanel().margin({bottom:12})},(r:Rule)=>r.id+'-'+this.displayLedger.state.clock)
    this.section('商户分类学习','仅在本机当前账本生效，收入和支出分别设置。停用后保留历史，重新启用会沿用之前的样本。自定义规则仍优先。')
    if(!this.learningEnabled){this.hint('学习总开关已关闭，以下商户设置暂不参与自动归类。')}
    this.input({label:'搜索学习记录',value:this.learningQuery,change:(v:string)=>{this.learningQuery=v;this.learningLimit=15;}})
    ForEach(this.learningList().slice(0,this.learningLimit),(v:MerchantHistory)=>{
      Column({space:8}){
        Text(v.merchant+' · '+(v.direction==='INCOME'?'收入':'支出')+(v.enabled?' · '+v.count+' 笔':'')).width('100%').fontSize(15)
        Text(v.categoryId?'已学会 · '+this.categoryLabel(v.categoryId):v.reason).width('100%').fontSize(14).fontColor($r('app.color.soft'))
        Row({space:8}){
          Button(v.enabled?'停用学习':'启用学习').quietButton().layoutWeight(1).enabled(!this.busy).onClick(()=>this.toggleLearningRow(v))
          Button('重新学习').quietButton().layoutWeight(1).enabled(!this.busy&&v.enabled&&v.count>0).onClick(()=>this.relearnMerchant(v))
        }.width('100%')
      }.glassPanel().margin({top:10})
    },(v:MerchantHistory)=>JSON.stringify([this.learningKey(),v.direction,v.merchant,v.count,v.enabled,v.categoryId,v.reason,this.learningRevision]))
    if(this.learningList().length>this.learningLimit){Button('加载更多商户').quietButton().width('100%').onClick(()=>this.learningLimit+=15)}
  }
  ruleDescription(r:Rule):string{try{if(r.kind!=='COMPOSITE')return r.pattern;const parsed=JSON.parse(r.pattern) as RuleConditionView;return parsed.conditions.map((c:Condition)=>(c.field==='MERCHANT'?'商户':c.field==='PRODUCT'?'商品':c.field==='ACCOUNT'?'账户':'类型')+' '+(c.field==='ACCOUNT'?this.displayLedger.name('account',c.value):c.value==='EXPENSE'?'支出':c.value==='INCOME'?'收入':c.value)).join(' · ');}catch{return '规则需要核对';}}
  refreshDiagnostics():void{
    this.diagnosticProbe=diagnostics.monitoring();this.diagnosticText=diagnostics.summary();
  }
  @Builder diagnosticsPage(){this.header('诊断与反馈',true);Column({space:16}){
    Text('本机识别 · 近 7 天').fontSize(18).fontWeight(FontWeight.Medium).width('100%')
    this.hint(this.diagnosticText)
    this.hint('按最近 120 条日志汇总。通过表示达到核对条件，不代表分类或入账正确。')
    Row({space:10}){
      Button('刷新统计').quietButton().layoutWeight(1).onClick(()=>this.refreshDiagnostics())
      Button(this.diagnosticProbe?'停止专项诊断':'诊断 15 分钟').quietButton().layoutWeight(1).onClick(()=>{diagnostics.setProbe(!diagnostics.monitoring());this.refreshDiagnostics();})
    }
    this.hint('专项诊断仅增加截屏、图片处理、文字识别和核对阶段的耗时。15 分钟或重启后自动停止。不记录文字、截图、账户和密钥，也不会上传。')
    Button('导出脱敏日志').actionButton().width('100%').onClick(()=>this.run(async()=>{if(await saveDiagnostic(this.context()))this.toast('日志已保存');}));Button('清空诊断记录').quietButton().width('100%').onClick(()=>{diagnostics.clear();this.refreshDiagnostics();this.toast('诊断记录已清空');});this.hint('反馈时请附问题发生的操作步骤和时间。你可以自行选择是否提供脱敏后的账单样例。')}.glassPanel();}
  @StorageLink('shortcutCommand') @Watch('routeShortcut') shortcutCommand:string='';
  @StorageProp('quickSmallWindow') quickSmallWindow:boolean=false;
  @StorageProp('lastQuickResult') lastQuickResult:string='';
  @State quickStarted:boolean=false;
  @State quickHint:string='';
  @State quickHelp:boolean=false;
  routeShortcut():void{
    if(!this.shortcutCommand||!this.captureReady||!this.loaded||!this.captureAppForeground||this.privacyBlocked)return;
    // Clear before invoking a handler: @StorageLink may notify synchronously.
    const route=shortcutRoute(this.shortcutCommand);this.shortcutCommand='';
    if(!route)return;
    const allowed=route==='entry'?canShowQuickEntry(this.page):this.isTab(this.page)||this.page==='快捷记账';
    if(this.busy||this.transitioning||this.captureOpening||this.quickStarted||!allowed||
      this.privacyBusy||this.blindPending||this.privateConfirmShown||this.protectedClock||this.holdingTotal>0){
      this.toast('请先完成当前操作');return;
    }
    if(route==='write')this.begin();
    else if(route==='album')this.screenshot();
    else if(route==='review')this.navigate('待核对');
    else if(route==='budget')this.navigate('预算');
    else if(route==='entry'&&this.page!=='快捷记账')this.navigate('快捷记账');
  }
  async recognizePrevious():Promise<void>{
    if(this.quickStarted||this.privacyBlocked||!this.captureAppForeground||!this.captureReady||
      this.privateConfirmShown||this.privacyBusy||this.protectedClock||!canShowQuickEntry(this.page))return;
    const store=this.store,book=this.ledgerID;
    if(this.privacyEnabled){this.toast('隐私锁开启时，请使用闪控球或从相册选图');return;}
    this.quickHint=shortcutIssue(this.captureAccess.api>=21&&this.captureAccess.captureGranted,this.cloudOnly,
      this.busy||this.transitioning||this.captureTaskActive||this.captureOpening,this.capturePendingCount);
    if(this.quickHint){this.toast(this.quickHint);return;}
    const valid=():boolean=>this.store===store&&book===this.ledgerID&&this.captureReady&&!this.cloudOnly&&!this.privacyBlocked;
    this.quickStarted=true;
    try{
      await quickCapture.capturePrevious(this.context(),{
        ledgerID:book,
        details:this.ballDetails&&!this.privacyEnabled,
        saved:(r:Receipt):boolean=>exactSavedCapture(savedCaptureRows(store.ledger,r),r,book),
        similar:(r:Receipt):boolean=>captureAlreadySaved(store.ledger,r),
        category:(r:Receipt):string=>{
          const id=this.receiptAccount(r)?.entity_id||(r.direction==='INCOME'||r.account?'':this.availableAccounts()[0]?.entity_id||'');
          const d=this.receiptDecision(r,id);
          return d.needsReview||!d.categoryId?'':this.categoryLabel(d.categoryId);
        }
      },valid);
    }catch(e){
      this.quickHint=(e as Error).message||'窗口未收起，请重试';
      if(this.captureAppForeground&&!this.privacyBlocked)this.toast(this.quickHint);
    }finally{this.quickStarted=false;this.incomingChanged();}
  }
  async lastPosted():Promise<void>{
    if(this.privacyBlocked||this.busy||!this.captureAppForeground||this.quickStarted||this.page!=='快捷记账')return;
    const hit=quickCapture.recentMatch(this.store.storageNamespace,this.ledgerID);
    if(!hit){this.toast('原单入口已失效，请重新识别');return;}
    const rows=savedCaptureRows(this.store.ledger,hit);
    await this.reviewPosted(rows,!exactSavedCapture(rows,hit,this.ledgerID));
  }
  @Builder previousButton(){
    if(this.privacyEnabled){this.hint('隐私锁会在离开时锁住账本，请使用闪控球或从相册选图。')}
    else{Button(this.quickStarted?'正在识别…':'识别上一页').id('quick-previous').actionButton().width('100%')
      .enabled(!this.quickStarted&&!this.busy&&!this.captureTaskActive&&this.capturePendingCount<5&&!this.cloudOnly)
      .onClick(()=>this.recognizePrevious())}
  }
  @Builder shortcutsPage(){
    this.header('快捷记账',true)
    Column({space:12}){
      Row(){
        Text('识别支付账单').fontSize(19).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink')).layoutWeight(1)
        Text('仅本机').fontSize(13).fontColor($r('app.color.brand'))
      }.width('100%')
      this.hint('请先打开微信或支付宝单笔详情。点下方按钮会收起归账，只识别上一页一次，核对后才保存。')
      if(!this.captureAccess.captureGranted){
        this.hint(captureAvailability(this.captureAccess))
        if(this.captureAccess.api>=21){
          Button('允许单次截屏').actionButton().width('100%').onClick(()=>this.run(async()=>{await this.requestScreenAccess();}))
        }
      }else if(this.cloudOnly){this.hint('仅云端模式下请使用相册识别，不会上传当前屏幕。')}
      else{this.previousButton()}
      if(this.quickHint||this.lastQuickResult){this.hint(this.quickHint||('上次识别 · '+this.lastQuickResult))}
      if(!this.privacyEnabled&&this.lastQuickResult&&quickCapture.recentMatch(this.store.storageNamespace,this.ledgerID)){
        Button('查看已记账单').quietButton().width('100%').onClick(()=>this.lastPosted())
      }
      Button(this.quickHelp?'收起说明':'怎样添加快捷入口？').quietButton().width('100%').onClick(()=>this.quickHelp=!this.quickHelp)
      if(this.quickHelp){
        this.hint('控制中心 · 智慧生活 → 场景 → 创建场景。条件选手动点击，任务选个人设备 → 本设备 → 应用服务 → 控制应用 → 打开归账。再从控制中心的编辑页添加此场景。点场景后，向上滑收起控制中心。')
        this.hint('应用栏 · 从屏幕侧边向内滑并停顿，在应用栏编辑页添加归账。设备需支持智慧多窗。')
        this.hint('长按桌面图标可选择快捷识别或添加服务卡片。系统界面可能因机型而异。')
      }
    }.glassPanel()
    this.section('快捷入口')
    Column({space:8}){
      this.settingsRow('待核对',this.capturePendingCount+' 笔','receipt',()=>this.navigate('待核对'))
      this.settingsRow('直接记一笔','填写金额与分类','edit',()=>this.begin())
      this.settingsRow('从相册识别','也可通过系统分享发送单张截图','scan',()=>this.screenshot())
    }.glassPanel()
    this.section('识别设置')
    Column({space:8}){
      this.settingsRow('闪控球与截屏',ballAvailability(this.captureAccess,this.captureBallActive,this.ballSingle),'scan',()=>this.navigate('截屏与实况窗'))
      this.settingsRow('分类规则',this.learningEnabled?'纠错学习开启':'纠错学习关闭','edit',()=>this.navigate('分类规则'))
      this.settingsRow('大模型识别',this.cloudOnly?'仅云端':'优先本机','settings',()=>this.navigate('大模型识别'))
      this.settingsRow('诊断与反馈','查看本机识别记录','receipt',()=>this.navigate('诊断与反馈'))
    }.glassPanel()
  }

  captureLine(item:CaptureItem):string{
    const fx=receiptCurrency(item.receipt.raw);
    const code=fx?(fx.conflict||!fx.code?'币种待核对':fx.code):'CNY';
    const amount=fx?.value||item.receipt.amount;
    return (item.ledgerID?'「'+this.displayLedger.name('ledger',item.ledgerID)+'」':'账本待确认 · ')+(item.receipt.direction==='INCOME'?'收入 ':'支出 ')+amount+' '+code+' · '+
      (item.receipt.occurredAt?dateText(item.receipt.occurredAt):'时间待核对');
  }
  async selectPending(item:CaptureItem,dismiss:boolean):Promise<void>{
    if(!['待核对','截屏与实况窗'].includes(this.page)||!this.captureReady)return;
    const origin=this.page;
    await this.run(async()=>{
      const store=this.store,namespace=store.storageNamespace,book=this.ledgerID;
      const snapshot=quickCapture.selected(namespace,item);
      if(dismiss){
        const result=await this.protectedDialog({
          title:'忽略这笔待核对？',
          message:snapshot.receipt.merchant.slice(0,80)+'\n'+this.captureLine(snapshot)+'\n只移除此条待核对，已入账记录不变。',
          buttons:[{text:'取消',color:'#697382'},{text:'确认忽略',color:'#C9482F'}]
        });
        if(result.index!==1)return;
      }else{await receiptLiveView.stop();}
      if(this.store!==store||this.ledgerID!==book||!this.captureReady||this.page!==origin)throw new Error('页面或账本已切换，请重新选择');
      const chosen=quickCapture.selected(namespace,snapshot);
      if(dismiss){
        await quickCapture.acknowledgeSelected(namespace,[chosen]);
        this.incomingChanged();
        this.toast('已忽略这笔待核对');
        return;
      }
      if(await this.reviewPendingSnapshot(chosen))this.editReturn=origin;
    });
  }
  async batchPending(dismiss:boolean):Promise<void>{
    if(!this.captureReady||this.page!=='待核对')return;
    await this.run(async()=>{
      const store=this.store,book=this.ledgerID,namespace=store.storageNamespace;
      const items=this.pendingScreens.map((i:CaptureItem)=>quickCapture.selected(namespace,i));
      if(!items.length)return;
      const plan=dismiss?undefined:capturePlan(store.ledger,book,items,this.savedControls(),this.learningEnabled);
      if(plan&&!plan.ready.length){this.toast('这些账单需要逐笔核对，未写入账本');return;}
      const targets=plan?plan.ready.map((r)=>r.item):items.filter((i:CaptureItem)=>i.ledgerID===book);
      if(!targets.length){this.toast('当前账本没有可批量处理的待办，旧版待办请逐笔确认');return;}
      const result=await this.protectedDialog({
        title:(plan?'核对入账 ':'忽略待办 ')+targets.length+' 笔？',
        message:plan?plan.summary:targets.map((i:CaptureItem)=>i.receipt.merchant.slice(0,40)+' · '+this.captureLine(i)).join('\n')+
          '\n\n只移除以上待办，已记账单不变。',
        buttons:[{text:'取消',color:'#697382'},{text:plan?'确认记录 '+targets.length+' 笔':'确认忽略',color:plan?'#2868D8':'#C9482F'}]
      });
      if(result.index!==1)return;
      if(this.page!=='待核对'||this.store!==store||this.ledgerID!==book||!this.captureReady)throw new Error('账本已变化，请重新核对');
      if(plan){
        await store.update((l:Ledger)=>{
          const current=quickCapture.pendingItems(namespace);
          if(JSON.stringify(current)!==JSON.stringify(items))throw new Error('待办变化，请重新核对');
          saveCapturePlan(l,book,current,plan,this.savedControls(),this.learningEnabled,()=>util.generateRandomUUID(true));
        });
      }
      // A crash after persisting the ledger can only leave a review, never an extra transaction.
      try{await quickCapture.acknowledgeSelected(namespace,targets);}
      catch(e){
        if(!plan)throw e as Error;
        this.refresh();this.incomingChanged();this.toast('已记账，待办稍后核验，不会重复写入');return;
      }
      this.incomingChanged();
      this.toast((plan?'已记录 ':'已忽略 ')+targets.length+' 笔');
    });
  }
  @Builder pendingList(){
      Text('当前空间待核对 '+this.capturePendingCount+' 笔').fontSize(14).fontColor($r('app.color.ink')).width('100%')
      if(this.page==='待核对'&&this.capturePendingCount>1){
        Row({space:10}){
          Button('批量核对').id('pending-review').quietButton().layoutWeight(1).onClick(()=>this.batchPending(false))
          Button('忽略本账本').id('pending-ignore').quietButton().layoutWeight(1).onClick(()=>this.batchPending(true))
        }.width('100%')
        this.hint('批量仅处理当前账本。旧版待办、收入、退款和疑似重复请逐笔核对。')
      }else if(!this.capturePendingCount){this.hint('暂无待核对账单')}
      ForEach(this.pendingScreens,(item:CaptureItem)=>{
        Column({space:8}){
          Text(item.receipt.merchant||'商户待补充').fontSize(16).fontColor($r('app.color.ink')).maxLines(2).width('100%')
          Text(this.captureLine(item)).fontSize(14).fontColor($r('app.color.soft')).width('100%')
          if(!item.ledgerID){this.hint('旧版待办，请先确认所属账本。')}
          else if(item.ledgerID!==this.ledgerID){this.hint('请切换到来源账本核对。')}
          else if(canClearPosted(item,savedCaptureRows(this.displayLedger,item.receipt),this.ledgerID)){this.hint('已有相同交易号，核对可查看原单并移出待办。')}
          else if(captureAlreadySaved(this.displayLedger,item.receipt)){this.hint('疑似重复，查看原单后仍保留待办。')}
          else if(item.receipt.warnings.length){this.hint(item.receipt.warnings.slice(0,2).join(' · '))}
          Row({space:10}){
            Button('核对这笔').quietButton().layoutWeight(1).enabled(!this.busy).onClick(()=>this.selectPending(item,false))
            Button('忽略这笔').quietButton().layoutWeight(1).enabled(!this.busy).onClick(()=>this.selectPending(item,true))
          }.width('100%')
        }.padding(12).backgroundColor($r('app.color.field')).borderRadius(16).width('100%')
      },(item:CaptureItem)=>item.id+'-'+item.createdAt+'-'+this.ledgerID+'-'+this.displayLedger.state.clock)
  }
  @Builder capturePage(){
    this.header('截屏与实况窗',true)
    Column({space:12}){
      Row(){Text('返回后自动打开核对').fontSize(16).layoutWeight(1);Toggle({type:ToggleType.Switch,isOn:this.captureAutoReview}).selectedColor($r('app.color.brand')).onChange((v:boolean)=>{this.captureAutoReview=v;this.uiPrefs?.put('capture-auto-review',v).then(()=>this.uiPrefs?.flush()).catch(()=>this.toast('设置暂未保存'));this.maybeAutoReview().catch(()=>{});})}
      this.hint('只处理你主动发起的单次截屏。返回归账后打开核对；正在编辑时不打断。识别结果先保存在当前空间，确认后才入账。识别后可点闪控球上的提示，直接核对这笔账单。')
      if(this.capturePendingCount>0){this.pendingList()}
      else{this.hint('当前空间暂无待核对账单')}
    }.glassPanel().margin({bottom:16})
    Column({space:16}){Text('截图分享').fontSize(20).fontWeight(FontWeight.Medium);this.hint('在账单页截屏，点系统分享，再选择归账。只读取你分享的一张图片，确认后才入账。');Button('从相册选择').quietButton().width('100%').onClick(()=>this.screenshot());}.glassPanel()
    Column({space:12}){
      Text(captureAvailability(this.captureAccess)).fontSize(14).fontColor($r('app.color.ink')).width('100%')
      if(!this.captureAccess.captureGranted){Button('申请本次截屏授权').quietButton().width('100%').enabled(!this.busy&&this.captureAccess.api>=21).onClick(()=>this.run(async()=>{await this.requestScreenAccess();}))}
    }.glassPanel().margin({top:16})
    this.ballSettings()
    Column({space:16}){
      Text('倒计时截屏').fontSize(20).fontWeight(FontWeight.Medium).width('100%')
      this.hint('倒计时结束时截取一张。仍停留在归账、超时或重启时取消，不会补截。')
    Select([{value:'5 秒'},{value:'10 秒'},{value:'20 秒'},{value:'60 秒'}]).selected(0).value(this.captureDelaySeconds+' 秒后截屏').optionField().width('100%').onSelect((i:number)=>this.captureDelaySeconds=[5,10,20,60][i]);Button(this.captureDelaySeconds+' 秒后截屏一次').actionButton().width('100%').enabled(this.captureAccess.api>=21&&this.captureAccess.captureGranted&&!this.cloudOnly&&!this.captureTaskActive&&!this.captureBallActive&&this.capturePendingCount<5).onClick(()=>this.run(async()=>{if(this.cloudOnly)throw new Error('仅云端模式请使用截图分享');try{this.getUIContext().getFocusController().clearFocus();}catch{}try{await quickCapture.schedule(this.context(),this.captureDelaySeconds,this.ledgerID);}catch(e){this.captureSessionState=(e as Error).message||'本次截屏未能开始，没有读取画面';throw e as Error;}}));Button('取消本次截屏').quietButton().width('100%').enabled(this.captureTaskActive).onClick(()=>{quickCapture.cancelScheduled();});if(this.captureSessionState){Text(this.captureSessionState).fontSize(14).fontColor($r('app.color.soft')).width('100%')}
    }.glassPanel().margin({top:16})
    Column({space:16}){Text('实况窗进度').fontSize(20).fontWeight(FontWeight.Medium);Row(){Text('显示批量识别进度').fontSize(16).layoutWeight(1);Toggle({type:ToggleType.Switch,isOn:this.importProgressEnabled}).selectedColor($r('app.color.brand')).onChange((v:boolean)=>{this.importProgressEnabled=v;if(!v)importLiveProgress.stop().catch(()=>{});this.uiPrefs?.put('import-progress-enabled',v).then(()=>this.uiPrefs?.flush()).catch(()=>this.toast('设置暂未保存'));})};this.hint('本机识别多张持仓图时，尝试在系统实况窗显示张数。需要华为开通场景权限。应用内始终显示进度，取消后不会保存。');Text(this.liveStatus).fontSize(14).fontColor($r('app.color.soft')).width('100%');if(this.importProgressReport){this.hint('最近一次批量识别 · '+liveReportText(this.importProgressReport,this.ballTrial,true));}if(this.receiptCardState){this.hint('系统卡片检查 · '+liveReportText(this.receiptCardState,this.ballTrial));}this.hint('需华为批准持续进度场景并按要求更新授权。系统进度卡片仅显示处理张数，不显示金额、商户、账户或证券名称；全部结果回到应用内核对。');Button('重新检查能力').quietButton().width('100%').enabled(!this.busy).onClick(()=>this.run(async()=>{await this.checkCapture();}));this.hint('测试卡片只检查系统显示能力，不读取截图、不产生账单。');Button('测试系统卡片').quietButton().width('100%').enabled(!this.busy&&this.captureAccess.api>=24).onClick(()=>this.run(async()=>{await receiptLiveView.probe();}));Button('结束测试卡片').quietButton().width('100%').enabled(!this.busy).onClick(()=>this.run(async()=>{await receiptLiveView.stop();}));}.glassPanel().margin({top:16})
    this.hint('纯血鸿蒙目前不开放通过无障碍读取其他应用页面。可用单次截屏、系统分享或相册识别。闪控球是否可用以当前授权状态为准；实况窗需单独开通对应场景权益。')
  }
  @Builder extraPage(route:string){if(route==='待核对'){
    this.header('待核对',true)
    Column({space:12}){this.hint('核对后保存到「'+this.displayLedger.name('ledger',this.ledgerID)+'」。忽略只移除待办，已记账单不变。');this.pendingList()}.glassPanel()
  }else if(route==='截屏与实况窗'){this.capturePage();}else if(route==='大模型识别'){this.cloudPage();}else if(route==='智能导入'){this.importHome();}else if(route==='核对导入'){this.importReview();}else if(route==='导入行修正'){this.importRepair();}else if(route==='分类映射'){this.importMapping();}else if(route==='导入列匹配'){this.importColumns();}else if(route==='持仓截图核对'){this.holdingsReview();}else if(route==='分类规则'){this.rulePage();}else if(route==='诊断与反馈'){this.diagnosticsPage();}else if(route==='快捷记账'){this.shortcutsPage();}}

  selectItems(labels:string[]):SelectOption[]{return labels.map((value:string):SelectOption=>({value:value}));}
  investmentDataIssue(entity:string):string{try{if(entity==='dividend')dividends(this.displayLedger,this.investmentAccount);else if(entity==='repo')repos(this.displayLedger,this.investmentAccount);else importHistory(this.displayLedger,this.ledgerID);return '';}catch(e){return '数据需核对，原记录已保留：'+(e as Error).message;}}
  myDividends():InvestmentDividend[]{try{return dividends(this.displayLedger,this.investmentAccount).sort((a:InvestmentDividend,b:InvestmentDividend)=>b.ex_date.localeCompare(a.ex_date));}catch(e){return [];}}
  beginDividend(d?:InvestmentDividend,position?:Position):void {
    if(!this.investmentAccount){this.toast('请先选择人民币投资账户');return;}
    this.dividendEditing=d?JSON.parse(JSON.stringify(d)) as InvestmentDividend:undefined;
    const p=position||this.currentPositions()[0];const form:Record<string,string>={};form['id']=d?.id||util.generateRandomUUID(true);form['symbol']=d?dividendSymbol(d):p?.symbol||'';form['name']=d?.name||p?.name||'';form['record']=d?.record_date||'';form['ex']=d?.ex_date||'';form['payment']=d?.payment_date||'';form['quantity']=d?.entitled_quantity||'';form['expected']=d?moneyText(d.expected_net_minor):'';form['net']=d?.actual_net_minor!=null?moneyText(d.actual_net_minor):'';form['received']=d?.received_at?dateText(d.received_at):'';form['legacy']=d?.legacy_trade_id||'';form['included']=d?.included_in_opening?'是':'否';form['confirmed']=d?.entitlement_confirmed?'是':'否';this.dividendForm=form;this.navigate('编辑分红');
  }
  async refreshDividends():Promise<void>{await this.run(async()=>{
    this.pro.require('dividend_announcements');if(!this.investmentAccount)throw new Error('请先选择投资账户');const account=this.investmentAccount,events=trades(this.displayLedger,account),symbols=Array.from(new Set(events.map((t:Trade)=>t.market+':'+t.instrument_code)));const fetched=await new DividendClient().fetch(symbols.slice(0,50));this.announcementReviews=[];const issues:string[]=[];let added=0;
    if(symbols.length>50)issues.push('每次最多检查50只，请分账户查看');
    for(const result of fetched){if(result.error)issues.push(result.symbol+'：'+result.error);for(const a of result.rows){const deleted=dividends(this.store.ledger,account,true).filter((d:InvestmentDividend)=>!!this.store.ledger.find('investment_dividend',d.id)?.deleted);const match=matchAnnouncement(a,account,trades(this.store.ledger,account),dividends(this.store.ledger),deleted);if(match.ignored)continue;if(!match.reasons.length&&match.draft){const draft=match.draft;try{await this.store.update((l:Ledger)=>saveDividend(l,draft,true));added++;}catch(e){match.reasons.push((e as Error).message);this.announcementReviews=this.announcementReviews.concat([match]);}}else this.announcementReviews=this.announcementReviews.concat([match]);}}
    this.dividendInfo='已新增 '+added+' 项分红计划，'+this.announcementReviews.length+' 项需核对。'+issues.join('；');this.toast('公告检查完成，未更改现金余额');
  });}
  reviewAnnouncement(match:DividendMatch):void {
    if(match.existingId){const d=this.myDividends().find((v:InvestmentDividend)=>v.id===match.existingId);if(d){this.beginDividend(d);return;}}
    if(!match.draft){this.toast(match.reasons.join('；'));return;}this.beginDividend(match.draft);this.dividendForm['confirmed']='否';
  }
  @Builder formField(form:string,key:string,label:string){
    this.input({label:label,value:form==='dividend'?this.dividendForm[key]||'':this.repoForm[key]||'',controlID:(form==='dividend'?'div-':'repo-')+key,change:(v:string)=>{if(form==='dividend')this.dividendForm[key]=v;else this.repoForm[key]=v;}})
  }
  async commitDividend():Promise<void>{await this.run(async()=>{
    const f=this.dividendForm,parts=(f['symbol']||'').split(':');const d:InvestmentDividend=this.dividendEditing?JSON.parse(JSON.stringify(this.dividendEditing)) as InvestmentDividend:{id:f['id'],account_id:this.investmentAccount,instrument_code:'',market:'',name:'',record_date:'',ex_date:'',entitled_quantity:'',expected_net_minor:0};d.instrument_code=parts[1]||'';d.market=parts[0]||'';d.name=f['name'];d.record_date=f['record'];d.ex_date=f['ex'];d.payment_date=f['payment']||null;d.entitled_quantity=f['quantity'];d.expected_net_minor=this.cashNumber(f['expected']);d.actual_net_minor=f['net'].trim()?this.cashNumber(f['net']):null;d.received_at=d.received_at&&dateText(d.received_at)===f['received']?d.received_at:f['received'].trim()?parseDate(f['received']):null;d.legacy_trade_id=f['legacy']||null;d.included_in_opening=f['included']==='是';d.entitlement_confirmed=f['confirmed']==='是';
    await this.store.update((l:Ledger)=>saveDividend(l,d,!this.displayLedger.find('investment_dividend',d.id)));this.refresh();this.navigate('分红登记');this.toast('分红已保存，不自动增加现金余额');
  });}
  @Builder dividendPage(){
    this.header('分红登记',true)
    Text(this.investmentDataIssue('dividend')).fontSize(13).fontColor($r('app.color.expense'))
    Column({space:14}){this.hint('收益包含已确认的应收和已到账分红。到账登记不会自动改现金；现金已含到账金额时，请核对余额校准，避免叠加。');Button('新增分红计划').actionButton().width('100%').onClick(()=>this.beginDividend());Button('获取公开分红公告').quietButton().width('100%').onClick(()=>this.refreshDividends());if(this.dividendInfo){this.hint(this.dividendInfo)}}.glassPanel()
    ForEach(this.announcementReviews,(m:DividendMatch)=>{Column({space:12}){Text(m.announcement.name+' · '+m.announcement.exDate).fontSize(17);this.hint(m.reasons.join('；'));Button('核对公告信息').quietButton().width('100%').onClick(()=>this.reviewAnnouncement(m))}.glassPanel().margin({top:14})},(m:DividendMatch)=>m.announcement.symbol+'-'+m.announcement.exDate)
    ForEach(this.myDividends(),(d:InvestmentDividend)=>{Column({space:12}){Text(d.name+' · '+dividendStatus(d)).fontSize(18).fontWeight(FontWeight.Medium);this.hint('登记 '+d.record_date+' · 除息 '+d.ex_date);Text('预计净分红 ¥'+moneyText(d.expected_net_minor)).fontSize(16);if(d.received_at){this.hint('实际到账 ¥'+moneyText(d.actual_net_minor!));}Button('修改或确认到账').quietButton().width('100%').onClick(()=>this.beginDividend(d))}.glassPanel().margin({top:14})},(d:InvestmentDividend)=>d.id+'-'+this.displayLedger.state.clock)
  }
  @Builder dividendEditor(){
    this.header(this.dividendEditing&&this.displayLedger.find('investment_dividend',this.dividendEditing.id)?'修改分红':'新增分红',true)
    Column({space:14}){
      this.formField('dividend','symbol','证券标识（如 SH:510300）');this.formField('dividend','name','证券名称');this.formField('dividend','record','权益登记日 YYYY-MM-DD');this.formField('dividend','ex','除息日 YYYY-MM-DD');this.formField('dividend','payment','预计到账日（可留空）');this.formField('dividend','quantity','登记日权益份额');
      Button('按登记日估算份额').quietButton().width('100%').onClick(()=>{try{const events=this.currentTrades().filter((t:Trade)=>t.market+':'+t.instrument_code===this.dividendForm['symbol']);this.dividendForm['quantity']=estimateDividendQuantity(events,this.dividendForm['record']);this.toast('请核对登记日最终份额');}catch(e){this.toast((e as Error).message);}})
      this.formField('dividend','expected','预计净分红（元）');this.formField('dividend','net','实际到账净额（未到账留空）');this.formField('dividend','received','实际到账时间（未到账留空）');
      Row(){Text('已核对登记日权益').layoutWeight(1);Toggle({type:ToggleType.Switch,isOn:this.dividendForm['confirmed']==='是'}).id('div-confirmed').onChange((v:boolean)=>this.dividendForm['confirmed']=v?'是':'否')}
      Row(){Text('这笔分红已包含在期初成本').layoutWeight(1);Toggle({type:ToggleType.Switch,isOn:this.dividendForm['included']==='是'}).onChange((v:boolean)=>this.dividendForm['included']=v?'是':'否')}
      Text('关联已有现金分红（避免重复）').fontSize(14)
      Select(this.selectItems(['无关联']).concat(this.currentTrades().filter((t:Trade)=>t.action==='DIVIDEND').map((t:Trade):SelectOption=>({value:t.name+' ¥'+moneyText(t.cash_minor-t.fee_minor)+' '+dateText(t.occurred_at)})))).optionField().width('100%').onSelect((i:number)=>this.dividendForm['legacy']=i?this.currentTrades().filter((t:Trade)=>t.action==='DIVIDEND')[i-1].id:'')
      this.hint('预计和实际净额需自行核对；含税公告、红利再投资及送转份额不能直接当作净现金分红。')
    }.glassPanel()
    Button('保存分红').actionButton().width('100%').margin({top:16}).enabled(!this.busy).onClick(()=>this.commitDividend())
    if(this.dividendEditing&&this.displayLedger.find('investment_dividend',this.dividendEditing.id)){Button('删除分红记录').quietButton().width('100%').margin({top:12}).onClick(()=>this.deleteInvestmentDocument('investment_dividend',this.dividendEditing!.id,'分红登记'))}
  }
  async deleteInvestmentDocument(entity:string,id:string,route:string):Promise<void>{const answer=await this.protectedDialog({title:'删除这项记录？',message:'只删除这项投资记录，不生成现金收支。',buttons:[{text:'取消',color:'#697382'},{text:'删除',color:'#C9482F'}]});if(answer.index!==1)return;await this.run(async()=>{await this.store.update((l:Ledger)=>{if(entity==='investment_dividend')removeDividend(l,id);else l.edit(entity,id,{},true);});this.navigate(route);});}
  myRepos():ReverseRepo[]{try{return repos(this.displayLedger,this.investmentAccount).sort((a:ReverseRepo,b:ReverseRepo)=>b.trade_date.localeCompare(a.trade_date));}catch{return [];}}
  beginRepo(r?:ReverseRepo,candidateIndex:number=-1):void{
    if(!this.investmentAccount){this.toast('请先选择人民币投资账户');return;}
    const candidate=this.repoCandidates[candidateIndex];
    if(candidate&&(candidate.availableRelative||candidate.withdrawableRelative)&&(!this.repoScreenshotDate||this.repoResolvedDate!==this.repoScreenshotDate)){
      this.toast('请填写原截图日期并换算相对日期，再核对这笔记录');return;
    }
    this.repoEditing=r?JSON.parse(JSON.stringify(r)) as ReverseRepo:undefined;this.repoImporting=candidateIndex>=0;this.repoCandidateIndex=candidateIndex;const c=candidateIndex>=0?this.repoCandidates[candidateIndex]:undefined;
    const form:Record<string,string>={};form['id']=r?.id||util.generateRandomUUID(true);form['market']=r?.market||(c?c.market:'SH');form['term']=c?(c.termDays?String(c.termDays):''):String(r?.term_days||1);form['trade']=r?.trade_date||c?.tradeDate||'';form['available']=r?.available_date||c?.availableDate||'';form['withdrawable']=r?.withdrawable_date||c?.withdrawableDate||'';form['principal']=r?moneyText(r.principal_minor):c?.principalMinor!=null?moneyText(c.principalMinor):'';form['rate']=r?.rate_percent||c?.ratePercent||'';form['expected']=r?moneyText(r.expected_interest_minor):c?.interestMinor!=null?moneyText(c.interestMinor):'';form['net']=r?.actual_interest_minor!=null?moneyText(r.actual_interest_minor):'';form['settled']=r?.settled_date||'';form['reference']=r?.reference||'';this.repoForm=form;this.navigate('编辑逆回购');
  }
  async readRepoScreenshot(cloud:boolean=false):Promise<void>{await this.run(async()=>{
    this.pro.require('repo_management');if(!this.investmentAccount)throw new Error('请先选择投资账户');const uri=(!cloud?this.localTestImages()[0]:'')||await this.ocr.chooseImage();if(!uri)return;this.repoCandidates=[];this.repoResolvedDate='';this.repoScreenshotDate='';this.repoInfo='';
    if(cloud||this.cloudOnly)this.repoCandidates=await this.cloud.repos(uri,this.cloudConfig());else{let lines:OCRLine[]=[];await this.ocr.readURI(uri,(found:OCRLine[])=>{lines=found;});this.repoCandidates=parseRepos(lines);}
    this.repoInfo=this.repoCandidates.length?'请逐项核对本金、利率和净收益，不导入汇总行。':'没有读出单笔逆回购，请选择包含品种、日期、本金和到期收益的截图，或手动新增。';this.navigate('逆回购截图核对');
  });}
  async commitRepo():Promise<void>{await this.run(async()=>{
    const f=this.repoForm;const r:ReverseRepo={id:f['id'],accountId:this.repoEditing?.accountId||this.investmentAccount,market:f['market'],term_days:Number(f['term']),trade_date:f['trade'],available_date:f['available'],withdrawable_date:f['withdrawable']||null,principal_minor:this.cashNumber(f['principal']),rate_percent:f['rate'],expected_interest_minor:signedMoney(f['expected']),actual_interest_minor:f['net'].trim()?signedMoney(f['net']):null,settled_date:f['settled']||null,reference:f['reference'],source:this.repoImporting?'截图核对':this.repoEditing?.source||'用户核对'};if(this.repoImporting)r.id=repoID(r);
    await this.store.update((l:Ledger)=>saveRepos(l,[r],this.repoImporting));this.refresh();if(this.repoImporting&&this.repoCandidateIndex>=0){this.repoCandidates=this.repoCandidates.filter((_v:RepoCandidate,i:number)=>i!==this.repoCandidateIndex);this.navigate(this.repoCandidates.length?'逆回购截图核对':'逆回购');}else this.navigate('逆回购');this.toast('已保存逆回购，不生成支出或自动改现金');
  });}
  @Builder repoPage(){
    this.header('逆回购',true)
    Text(this.investmentDataIssue('repo')).fontSize(13).fontColor($r('app.color.expense'))
    Column({space:14}){if(this.myRepos().length){this.hint(this.pendingRepoText())}
    this.hint('本金和利息独立记录，不计入日常收支；确认到账也不会自动增加现金，避免与券商现金余额重复。');Button('手动新增逆回购').actionButton().width('100%').onClick(()=>this.beginRepo());Button('选择逆回购截图').quietButton().width('100%').onClick(()=>this.readRepoScreenshot());Button('用云端识别逆回购').quietButton().width('100%').onClick(()=>this.readRepoScreenshot(true));if(this.repoInfo){this.hint(this.repoInfo)}Text(this.repoSummaryText()).fontSize(13).fontColor($r('app.color.soft')).lineHeight(21).width('100%').margin({top:12,bottom:12})}.glassPanel()
    ForEach(this.myRepos(),(r:ReverseRepo)=>{Column({space:12}){Text(repoName(r)+' · '+repoStatus(r)).fontSize(18).fontWeight(FontWeight.Medium);Text('本金 ¥'+moneyText(r.principal_minor)).fontSize(17);this.hint(r.trade_date+' → '+r.available_date+' 可用');this.hint('预计净收益 ¥'+moneyText(r.expected_interest_minor)+(r.settled_date?' · 已到账 ¥'+moneyText(r.actual_interest_minor!):''));Button('修改或确认到账').quietButton().width('100%').onClick(()=>this.beginRepo(r))}.glassPanel().margin({top:14})},(r:ReverseRepo)=>r.id+'-'+this.displayLedger.state.clock)
  }
  pendingRepoText():string{try{return '全部待确认收益（含未到期） ¥'+moneyText(repoSummary(this.myRepos()).expectedInterest);}catch{return '请核对重复记录或日期';}}
  repoSummaryText():string{try{const s=repoSummary(this.myRepos());return '待返本金 ¥'+moneyText(s.pendingPrincipal)+' · 到期待核对收益 ¥'+moneyText(s.maturedExpected)+' · 已确认收益 ¥'+moneyText(s.confirmedInterest);}catch(e){return (e as Error).message;}}
  @Builder repoReviewPage(){
    this.header('逆回购截图核对',true)
    Column({space:14}){
      this.hint(this.repoInfo)
      if(this.repoCandidates.some((c:RepoCandidate)=>!!c.availableRelative||!!c.withdrawableRelative)){
        this.input({label:'原截图日期 YYYY-MM-DD',controlID:'repo-shot-date',value:this.repoScreenshotDate,change:(v:string)=>{
          if(this.repoResolvedDate&&v!==this.repoResolvedDate){
            this.repoResolvedDate='';
            this.repoCandidates=this.repoCandidates.map((c:RepoCandidate):RepoCandidate=>{
              const updated=JSON.parse(JSON.stringify(c)) as RepoCandidate;
              if(c.availableRelative)updated.availableDate='';
              if(c.withdrawableRelative)updated.withdrawableDate='';
              updated.warnings=c.warnings.filter(w=>!w.startsWith('相对日期按截图日期'));
              return updated;
            });
          }
          this.repoScreenshotDate=v;
        }})
        Button('按截图日期换算相对日期').quietButton().width('100%').onClick(()=>{
          try{
            if(this.repoScreenshotDate>chinaDay())throw new Error('截图日期不能晚于今天');
            if(this.repoCandidates.some((c:RepoCandidate)=>c.tradeDate>this.repoScreenshotDate))throw new Error('截图日期不能早于交易日');
            this.repoCandidates=this.repoCandidates.map((c:RepoCandidate)=>resolveRepoDates(c,this.repoScreenshotDate));
            this.repoResolvedDate=this.repoScreenshotDate;
          }catch(e){this.toast((e as Error).message);}
        })
        if(!this.repoResolvedDate||this.repoResolvedDate!==this.repoScreenshotDate){this.hint('含相对日期的记录需先换算。仅采用截图当天的日期。')}
      }
    }.glassPanel()
    ForEach(this.repoCandidates,(c:RepoCandidate,index:number)=>{
      Column({space:12}){
        Text((c.market==='SH'?'沪市':c.market==='SZ'?'深市':'市场待核对')+' · '+(c.termDays?c.termDays+'天期':'期限待核对')).fontSize(18)
        this.hint('交易日 '+(c.tradeDate||'待核对')+' · 到期收益 '+(c.interestMinor===null?'待核对':'¥'+moneyText(c.interestMinor)))
        this.hint('本金 '+(c.principalMinor===null?'待核对':'¥'+moneyText(c.principalMinor))+' · 利率 '+(c.ratePercent?c.ratePercent+'%':'待核对'))
        this.hint('可用 '+(c.availableDate||c.availableRelative||'待核对')+' · 可取 '+(c.withdrawableDate||c.withdrawableRelative||'待核对'))
        this.hint(c.warnings.join('；'))
        Button('核对这笔逆回购').id('repo-candidate-'+index).quietButton().width('100%')
          .enabled(!this.busy&&(!(c.availableRelative||c.withdrawableRelative)||!!this.repoResolvedDate&&this.repoResolvedDate===this.repoScreenshotDate))
          .onClick(()=>this.beginRepo(undefined,index))
      }.glassPanel().margin({top:14})
    },(c:RepoCandidate,index:number)=>String(index)+'-'+JSON.stringify(c))
  }
  @Builder repoEditor(){
    this.header(this.repoEditing?'修改逆回购':'新增逆回购',true)
    Column({space:14}){Select([{value:'沪市'},{value:'深市'}]).optionField().width('100%').value(this.repoForm['market']==='SH'?'沪市':this.repoForm['market']==='SZ'?'深市':'请选择市场').selected(this.repoForm['market']==='SH'?0:this.repoForm['market']==='SZ'?1:-1).onSelect((i:number)=>this.repoForm['market']=i?'SZ':'SH');this.formField('repo','term','期限（天）');this.formField('repo','trade','交易日 YYYY-MM-DD');this.formField('repo','available','资金可用日 YYYY-MM-DD');this.formField('repo','withdrawable','资金可取日（可留空）');this.formField('repo','principal','本金（元）');this.formField('repo','rate','年化利率（%）');this.formField('repo','expected','预计净收益（元）');this.formField('repo','net','实际到账收益（未到账留空）');this.formField('repo','settled','实际到账日（未到账留空）');this.formField('repo','reference','流水标记（同日同额多笔时填写）');this.hint('不按名义天数推算净收益；本金不是日常支出，到账后请核对券商现金余额。')}.glassPanel()
    Button('保存逆回购').actionButton().width('100%').margin({top:16}).enabled(!this.busy).onClick(()=>this.commitRepo())
    if(this.repoEditing){Button('删除逆回购记录').quietButton().width('100%').margin({top:12}).onClick(()=>this.deleteInvestmentDocument('investment_repo',this.repoEditing!.id,'逆回购'))}
  }
  historyBatches():ImportBatch[]{try{return importHistory(this.displayLedger,this.ledgerID);}catch{return [];}}
  async undoBatch(id:string):Promise<void>{
    if(this.busy)return;
    try{
      const book=this.ledgerID,store=this.store,preview=previewImportUndo(store.ledger,id,book);
      if(!preview.eligible.length){
        await this.protectedDialog({title:preview.batch.undoneAt?'撤销结果':'当前没有可撤销的账单',message:undoDetails(preview),buttons:[{text:'知道了',color:'#2864CA'}]});
        return;
      }
      const answer=await this.protectedDialog({title:'撤销这次导入？',message:undoDetails(preview)+'\n仅移入回收站，可从回收站恢复。',buttons:[{text:'取消',color:'#697382'},{text:'确认撤销',color:'#2864CA'}]});
      if(answer.index!==1)return;
      await this.run(async()=>{
        let removed=0;
        await this.store.update((l:Ledger)=>{
          const current=previewImportUndo(l,id,book);
          if(store!==this.store||this.ledgerID!==book||JSON.stringify(current)!==JSON.stringify(preview))throw new Error('批次状态已变，请重新核对');
          removed=undoImport(l,id,book).removed;
        });
        if(this.importParsed&&this.currentImportScope()===this.importScope)this.rebuildImport(true);
        this.toast('已撤销 '+removed+' 笔，修改过的内容保留');
      });
    }catch(e){this.toast((e as Error).message);}
  }
  @Builder importHistoryPage(){
    this.header('导入历史',true)
    Text(this.investmentDataIssue('history')).fontSize(13).fontColor($r('app.color.expense'))
    this.hint('撤销仅移除本批次中本人可改、未经修改的账单，保留新建的分类。导入历史随完整备份保留，撤销产生的删除记录会正常同步。')
    if(!this.historyBatches().length&&!this.investmentDataIssue('history')){this.hint('本账本还没有导入记录')}
    ForEach(this.historyBatches(),(b:ImportBatch)=>{Column({space:12}){Text(b.source||'账单文件').fontSize(18).fontWeight(FontWeight.Medium);this.hint(dateText(b.createdAt)+' · '+b.added+' 笔');Text(batchAddedText(b)).fontSize(14).fontColor($r('app.color.brand'));Text('收入 ¥'+moneyText(b.incomeMinor)+' · 净支出 ¥'+moneyText(b.expenseMinor-(b.refundMinor||0))).fontSize(15);this.hint('源记录 '+b.sourceRows+' · 所选 '+b.selected);this.hint(importSkipText(b));Button(b.undoneAt?'查看撤销结果':b.added?'核对并撤销这次导入':'查看批次详情').quietButton().width('100%').enabled(!this.busy).onClick(()=>this.undoBatch(b.id))}.glassPanel().margin({top:14})},(b:ImportBatch)=>b.id+'-'+String(b.undoneAt||0))
  }
  fillBulk(direction:string):void{
    if(this.busy)return;
    const ids=direction?bulkCategoryIDs(this.displayLedger,this.historyResult().rows.slice(0,this.historyLimit),this.ledgerID,direction):[];
    if(ids.length>1000){this.toast('筛选范围过大，请缩小到 1000 笔以内');return;}
    if(direction&&!ids.length){this.toast('当前已加载的记录中没有符合条件的账单');return;}
    this.bulkIDs=ids;this.bulkCategoryID='';this.bulkDestination='';
  }
  toggleBulk(r:LedgerRecord,value:boolean):void{
    if(this.busy||!this.canEditBill(r)||value===this.bulkIDs.includes(r.entity_id))return;
    this.bulkIDs=value?this.bulkIDs.concat([r.entity_id]):this.bulkIDs.filter((id:string)=>id!==r.entity_id);
    if(!this.bulkIDs.length||!this.bulkDirection())this.bulkCategoryID='';
  }
  bulkDirection():string{
    const chosen=new Set<string>(this.bulkIDs);
    const rows=this.historyResult().rows.slice(0,this.historyLimit).filter((r:LedgerRecord)=>chosen.has(r.entity_id));
    if(!rows.length||rows.length!==chosen.size)return '';
    const direction=str(rows[0],'direction');
    return rows.every((r:LedgerRecord)=>!str(r,'to_account_id')&&!str(r,'refund_of_id')&&str(r,'direction')===direction)?direction:'';
  }
  otherBulkBooks():LedgerRecord[]{return this.displayLedger.active('ledger').filter((b:LedgerRecord)=>b.entity_id!==this.ledgerID);}
  async applyBulk(move:boolean):Promise<void>{
    if(this.busy)return;
    const count=this.bulkIDs.length;
    const ids=this.bulkIDs.slice(),book=this.ledgerID,store=this.store,destination=this.bulkDestination,category=this.bulkCategoryID;
    if(count>1000){this.toast('每次最多整理 1000 笔');return;}
    if(!count){this.toast('请先选择账单');return;}
    if(move&&!destination){this.toast('请先选择目标账本');return;}
    if(!move&&!this.bulkDirection()){this.toast('请选择同一方向的普通收支');return;}
    const versions=ids.map((id:string)=>JSON.stringify(store.ledger.find('txn',id)));
    if(move||count>1||!category){
      const result=await this.protectedDialog({
        title:move?'移动 '+count+' 笔账单？':category?'修改 '+count+' 笔分类？':'清空 '+count+' 笔分类？',
        message:move?'移至「'+this.displayLedger.name('ledger',destination)+'」后原分类会清空。退款与原消费需要一起移动。':
          (category?'所选账单将归入「'+this.categoryLabel(category)+'」。':'所选账单将改为未分类。')+'金额、账户和账单数量不变。',
        buttons:[{text:'取消',color:'#697382'},{text:move?'移动':'确认修改',color:'#2864CA'}]
      });
      if(result.index!==1)return;
    }
    if(store!==this.store||book!==this.ledgerID||this.page!=='批量整理'||JSON.stringify(this.bulkIDs)!==JSON.stringify(ids)||destination!==this.bulkDestination||category!==this.bulkCategoryID){this.toast('所选内容已变化，请重新核对');return;}
    const visible=new Set<string>(this.historyResult().rows.slice(0,this.historyLimit).map((r:LedgerRecord)=>r.entity_id));
    if(ids.some((id:string)=>!visible.has(id))){this.filterChanged();this.toast('所选账单已变化，请重新选择');return;}
    await this.run(async()=>{
      if(count>1||move)this.pro.require('bulk_organize');
      await store.update((l:Ledger)=>{
        if(ids.some((id:string,i:number)=>JSON.stringify(l.find('txn',id))!==versions[i]))throw new Error('所选账单已更新，请重新核对');
        bulkOrganize(l,{ids:ids,sourceBook:book,categoryID:move?undefined:category,destinationBook:move?destination:undefined});
      });
      this.bulkIDs=[];this.bulkCategoryID='';this.bulkDestination='';this.toast('已更新 '+count+' 笔，记录身份不变');
    });
  }
  @Builder bulkPage(){
    this.header('批量整理',true)
    this.billFilters()
    Column({space:12}){
      Row(){
        Text('已选 '+this.bulkIDs.length+' 笔').fontSize(18).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
        Blank()
        Button('取消全选').quietButton().height(38).backgroundColor(Color.Transparent).enabled(!this.busy&&this.bulkIDs.length>0).onClick(()=>this.fillBulk(''))
      }.width('100%')
      Row({space:8}){
        Button('全选支出').quietButton().id('bulk-expense').height(42).layoutWeight(1).onClick(()=>this.fillBulk('EXPENSE'))
        Button('全选收入').quietButton().id('bulk-income').height(42).layoutWeight(1).onClick(()=>this.fillBulk('INCOME'))
      }
      Text('全选仅包含已加载、本人可改的普通收支。划转和关联退款可手动勾选后移动。').fontSize(13).lineHeight(20).fontColor($r('app.color.soft'))
      if(this.bulkIDs.length&&!this.bulkDirection()){
        Text('批量分类需要选择同一方向的普通收支').fontSize(14).fontColor($r('app.color.expense'))
      }else{
        Button('分类 · '+this.categoryLabel(this.bulkCategoryID)).quietButton().id('bulk-category').width('100%')
          .enabled(!this.busy&&this.bulkIDs.length>0).onClick(()=>this.chooseCategory('批量整理',this.bulkDirection()))
        Button('应用分类到所选账单').quietButton().width('100%').enabled(!this.busy&&this.bulkIDs.length>0).onClick(()=>this.applyBulk(false))
      }
      if(this.otherBulkBooks().length){
        Select(this.selectItems(['选择目标账本']).concat(this.otherBulkBooks().map((b:LedgerRecord):SelectOption=>({value:this.displayLedger.name('ledger',b.entity_id)}))))
          .id('bulk-destination').value(this.bulkDestination?this.displayLedger.name('ledger',this.bulkDestination):'选择目标账本').optionField().width('100%')
          .onSelect((i:number)=>this.bulkDestination=i?this.otherBulkBooks()[i-1]?.entity_id||'':'')
        Button('移动所选账单').quietButton().width('100%').enabled(!this.busy&&!!this.bulkDestination&&this.bulkIDs.length>0).onClick(()=>this.applyBulk(true))
      }
    }.glassPanel()
    ForEach(this.historyResult().rows.slice(0,this.historyLimit),(r:LedgerRecord)=>{
      Row({space:12}){
        Checkbox({name:r.entity_id}).id('bulk-'+r.entity_id).select(this.bulkIDs.includes(r.entity_id)).enabled(!this.busy&&this.canEditBill(r)).onChange((v:boolean)=>this.toggleBulk(r,v))
        Column({space:5}){
          Text(str(r,'merchant')||'未填商户').fontSize(16).fontColor($r('app.color.ink'))
          Text((str(r,'to_account_id')?'划转':str(r,'refund_of_id')?'退款':str(r,'direction')==='INCOME'?'收入':'支出')+' ¥'+moneyText(num(r,'amount_minor'))+' · '+dateText(num(r,'occurred_at'))).fontSize(13).fontColor($r('app.color.soft'))
          Text(this.categoryLabel(str(r,'category_id'))+' · '+this.displayLedger.name('account',str(r,'account_id'))+(this.canEditBill(r)?'':' · 其他成员记录')).fontSize(13).fontColor($r('app.color.soft'))
        }.layoutWeight(1).alignItems(HorizontalAlign.Start)
      }.glassPanel().margin({top:10})
    },(r:LedgerRecord)=>r.entity_id+'-'+r.lamport)
    if(!this.historyResult().rows.length){this.hint('没有符合条件的流水')}
    if(this.historyLimit<this.historyResult().rows.length){
      Button('加载更多').quietButton().width('100%').onClick(()=>this.historyLimit+=50)
    }
  }
  openAdvanced():void{try{this.pro.require('advanced_statistics');this.advancedMonth=this.statsDate.slice(0,7);this.advancedYear=this.statsDate.slice(0,4);this.navigate('高级统计');}catch(e){this.toast((e as Error).message);}}
  monthlyReport():MonthlyInsight|undefined{try{return monthlyInsight(this.displayLedger,this.ledgerID,this.advancedMonth);}catch{return undefined;}}
  private insightSource?:Ledger;
  private insightKey:string='';
  private insightData?:MonthlyInsight;
  currentInsight():MonthlyInsight|undefined {
    const key=JSON.stringify([this.ledgerID,this.displayLedger.state.clock,this.advancedMonth,chinaDay()]);
    if(this.insightSource!==this.displayLedger||this.insightKey!==key){
      this.insightSource=this.displayLedger;this.insightKey=key;this.insightData=this.monthlyReport();
    }
    return this.insightData;
  }
  @Builder advancedPage(){
    this.header('高级统计',true)
    Column({space:16}){
      this.input({label:'月份 YYYY-MM',value:this.advancedMonth,change:(v:string)=>this.advancedMonth=v})
      if(this.currentInsight()){
        ForEach([this.currentInsight()!.current],(t:Totals)=>{this.statMetrics(t)},(t:Totals)=>JSON.stringify(t))
        Divider().color($r('app.color.divider'))
        Row({space:10}){
          Text('支出环比 '+changePercentage(this.currentInsight()!.current.expense,this.currentInsight()!.previous.expense)).layoutWeight(1).fontSize(14).fontColor($r('app.color.ink'))
          Text('同比 '+changePercentage(this.currentInsight()!.current.expense,this.currentInsight()!.lastYear.expense)).layoutWeight(1).fontSize(14).fontColor($r('app.color.ink'))
        }.width('100%')
        Text(this.currentInsight()!.count+' 笔收支。当前月按相同已过天数比较，转账不计收支，关联退款抵减到账期间支出。').fontSize(13).fontColor($r('app.color.soft')).lineHeight(21)
      }else{this.hint('请输入有效年月')}
    }.glassPanel().alignItems(HorizontalAlign.Start)
    this.section('年度报告')
    Column({space:14}){
      this.input({label:'报告年份',value:this.advancedYear,change:(v:string)=>this.advancedYear=v})
      this.annualChart()
      if(this.yearReport().length){
        Row(){
          Text('月份').width(40).fontSize(12).fontColor($r('app.color.soft'))
          ForEach(['收入','净支出','结余'],(label:string)=>{
            Text(label).textAlign(TextAlign.End).layoutWeight(1).fontSize(12).fontColor($r('app.color.soft'))
          },(label:string)=>label)
        }.width('100%')
        ForEach(this.yearReport(),(t:Totals,index:number)=>{
          Row({space:4}){
            Text((index+1)+'月').width(36).fontColor($r('app.color.soft')).fontSize(13)
            ForEach([t.income,t.expense,t.balance],(minor:number,j:number)=>{
              Text(moneyText(minor)).minFontSize(10).maxFontSize(14).maxLines(1).textAlign(TextAlign.End).layoutWeight(1)
                .fontColor(j===2?(minor<0?$r('app.color.expense'):$r('app.color.brand_deep')):$r('app.color.ink'))
            },(minor:number,j:number)=>String(j)+'-'+minor)
          }.width('100%').height(33).borderRadius(8)
            .backgroundColor(this.advancedMonth===this.advancedYear+'-'+String(index+1).padStart(2,'0')?$r('app.color.brand_soft'):Color.Transparent)
            .onClick(()=>this.advancedMonth=this.advancedYear+'-'+String(index+1).padStart(2,'0'))
        },(t:Totals,index:number)=>JSON.stringify([index,t.income,t.expense,t.balance,this.advancedYear]))
      }
      Button('导出年度报告 CSV').quietButton().width('100%').enabled(this.yearReport().length===12)
        .onClick(()=>this.run(async()=>{this.pro.require('advanced_statistics');const content=annualCSV(this.displayLedger,this.ledgerID,Number(this.advancedYear));await exportText(this.context(),'归账年度报告-'+this.advancedYear+'.csv',content);}))
    }.glassPanel()
    if(this.currentInsight()&&this.currentInsight()!.merchants.length){
      this.section('主要消费商户',this.advancedMonth+' · 按净支出排序')
      Column(){
        ForEach(this.currentInsight()!.merchants.slice(0,20),(m:MerchantTotal,i:number)=>{
          if(i>0){Divider().color($r('app.color.divider'))}
          Row({space:10}){
            Text(String(i+1)).fontSize(13).width(22).fontColor(i<3?$r('app.color.brand_deep'):$r('app.color.faint'))
            Text(m.name).layoutWeight(1).fontSize(15).maxLines(2).textOverflow({overflow:TextOverflow.Ellipsis}).fontColor($r('app.color.ink'))
            Text('¥ '+moneyText(m.minor)).fontWeight(FontWeight.Medium).fontSize(15).fontColor($r('app.color.ink'))
          }.width('100%').padding({top:14,bottom:14})
        },(m:MerchantTotal,i:number)=>JSON.stringify([i,m.name,m.minor]))
      }.glassPanel().padding({top:6,bottom:6,left:16,right:16})
    }
  }

  private annualSource?:Ledger;
  private annualKey:string='';
  private annualData:Totals[]=[];
  yearReport():Totals[]{
    const k=JSON.stringify([this.displayLedger.state.clock,this.ledgerID,this.advancedYear]);
    if(this.annualSource!==this.displayLedger||this.annualKey!==k){
      this.annualSource=this.displayLedger;this.annualKey=k;
      try{this.annualData=annualTotals(this.displayLedger,this.ledgerID,Number(this.advancedYear));}catch{this.annualData=[];}
    }
    return this.annualData;
  }
  annualBars():number[]{return this.yearReport().map((t:Totals)=>this.annualMetric==='结余'?t.balance:t.expense);}
  annualPeak():number{return this.annualBars().reduce((n:number,v:number)=>Math.max(n,Math.abs(v)),1);}
  @Builder annualChart(){
    if(this.yearReport().length){
      Row({space:8}){
        Button('净支出').ballChoiceStyle(this.annualMetric==='净支出').onClick(()=>this.annualMetric='净支出')
        Button('结余').ballChoiceStyle(this.annualMetric==='结余').onClick(()=>this.annualMetric='结余')
      }.width('100%')
      ForEach([this.annualBars()],(values:number[])=>{
        this.trendColumns(signedBars(values),this.advancedYear,true,this.annualMetric==='净支出')
      },(v:number[])=>JSON.stringify([this.advancedYear,this.annualMetric,v]))
      this.hint(this.annualMetric==='净支出'?'点柱形切换上方月份。绿色表示该月退款大于支出。':'点柱形切换上方月份。红色表示当月结余为负。')
    }else{this.hint('请填写 2000 到 2099 之间的年份。')}
  }

  @State dockHidden:boolean=false;
  @State private sideDock:boolean=false;
  @State private shortBookWindow:boolean=false;
  private dockDelta:number=0;
  private dockTimer:number=-1;
  private topReturn:string='设置';
  private fromAssets:boolean=false;
  private isTab(route:string):boolean{return ['账本','统计','设置'].includes(route);}
  private revealDock():void {
    if(this.dockTimer>=0)clearTimeout(this.dockTimer);
    this.dockTimer=-1;this.dockDelta=0;
    if(this.dockHidden)this.dockHidden=false;
  }
  private moveDock(offset:number):void{
    if(this.sideDock||!this.isTab(this.page)||this.reduceMotion||this.transitioning||offset===0)return;
    if(this.dockDelta*offset<0)this.dockDelta=0;
    this.dockDelta+=offset;
    if(this.dockDelta< -12){this.revealDock();return;}
    if(this.dockDelta>30)this.dockHidden=true;
    if(this.dockHidden){
      if(this.dockTimer>=0)clearTimeout(this.dockTimer);
      this.dockTimer=setTimeout(()=>this.revealDock(),1100);
    }
  }
  // A tab may be rebuilt after opening a detail. Keep only its scroll offset, never a second live page.
  private readonly tabScroll:Scroller[]=[new Scroller(),new Scroller(),new Scroller()];
  private readonly offsets:number[]=[0,0,0];
  private offsetScope:string='';
  private queuedTab:string='';
  private dockIndex(label:string):number{return ['账本','统计','设置'].indexOf(label);}
  private scrollerFor(route:string):Scroller|undefined{
    return this.isTab(route)?this.tabScroll[this.dockIndex(route)]:route==='分类规则'?this.ruleScroll:undefined;
  }
  private rememberTab():void{
    const scope=JSON.stringify([this.activeFamilyID,this.ledgerID,this.month,this.period,this.sideDock,this.shortBookWindow]);
    const reset=!!this.offsetScope&&scope!==this.offsetScope;
    this.offsetScope=scope;
    if(reset){this.offsets.fill(0);return;}
    const i=this.dockIndex(this.page);
    if(i>=0)this.offsets[i]=Math.max(0,this.tabScroll[i].currentOffset()?.yOffset||0);
  }
  private selectTab(label:string):void{
    if(this.busy||this.privacyBlocked||!this.isTab(this.page)||!this.captureAppForeground)return;
    if(this.transitioning){
      if(this.tabChange)this.queuedTab=label===this.page?'':label;
      return;
    }
    if(label===this.page){
      const scroller=this.tabScroll[this.dockIndex(label)];
      scroller.scrollTo({xOffset:0,yOffset:0,animation:!this.reduceMotion});
      this.revealDock();
      return;
    }
    this.navigate(label);
  }
  private newFromDock():void{
    if(this.transitioning||this.busy||this.privacyBlocked||!this.isTab(this.page)||!this.captureAppForeground)return;
    const origin=this.page;
    this.begin();
    this.editReturn=origin;
  }
  private routeMotion(route:string):TransitionEffect {
    if(this.reduceMotion)return TransitionEffect.IDENTITY;
    const editor=route==='记一笔';
    const dx=editor?0:this.navDirection*(this.tabChange?10:32);
    const enter=TransitionEffect.opacity(0).combine(TransitionEffect.translate({x:dx,y:editor?38:0}))
      .animation({duration:this.tabChange?178:228,delay:32,curve:curves.cubicBezierCurve(0.2,0,0.16,1)});
    const leave=TransitionEffect.opacity(0).combine(TransitionEffect.translate({y:editor?22:0}))
      .animation({duration:95,curve:Curve.EaseOut});
    return TransitionEffect.asymmetric(enter,leave);
  }
  private barMotion(side:boolean):TransitionEffect{
    if(this.reduceMotion)return TransitionEffect.IDENTITY;
    // The editor and the navigation bar share a position. Retire one before admitting the other.
    const show=TransitionEffect.opacity(0).combine(TransitionEffect.translate({x:side?-16:0,y:side?0:22}))
      .animation({delay:98,duration:162,curve:Curve.EaseOut});
    const hide=TransitionEffect.opacity(0).combine(TransitionEffect.translate({x:side?-12:0,y:side?0:18}))
      .animation({duration:90,curve:Curve.EaseOut});
    return TransitionEffect.asymmetric(show,hide);
  }
  @Builder tabButton(label:string,icon:Resource,activeIcon:Resource){
    Stack(){
      Button(label,{type:ButtonType.Normal}).height(52).width('100%').padding({top:25,left:0,right:0})
        .backgroundColor(Color.Transparent).borderRadius(26).stateEffect(true)
        .fontSize(11).fontWeight(this.page===label?FontWeight.Medium:FontWeight.Regular)
        .fontColor(this.page===label?$r('app.color.brand'):$r('app.color.soft'))
        .id('tab-'+label).accessibilityText(label+(this.page===label?'，已选中':''))
        .onClick(()=>this.selectTab(label))
      // Select the glyph in the reactive builder. Primitive color parameters in nested builders are snapshots.
      SymbolGlyph(this.page===label?activeIcon:icon).fontSize(22)
        .fontColor([this.page===label?$r('app.color.brand'):$r('app.color.soft')])
        .fontWeight(this.page===label?FontWeight.Medium:FontWeight.Regular)
        .translate({y:-8}).hitTestBehavior(HitTestMode.None).accessibilityLevel('no')
    }.layoutWeight(1).height(52)
  }
  @Builder tabItems(){
    this.tabButton('账本',$r('sys.symbol.book_pages'),$r('sys.symbol.book_pages_fill'))
    this.tabButton('统计',$r('sys.symbol.data_proportion'),$r('sys.symbol.data_proportion'))
    this.tabButton('设置',$r('sys.symbol.gearshape'),$r('sys.symbol.gearshape_fill'))
  }
  @Builder railDock(){
    Column({space:14}){
      Stack(){
        Button('记一笔',{type:ButtonType.Normal}).height(58).width(58).padding({top:25,left:0,right:0})
          .fontSize(11).borderRadius(29).backgroundColor($r('app.color.brand')).fontColor($r('app.color.on_brand'))
          .onClick(()=>this.newFromDock())
        SymbolGlyph($r('sys.symbol.plus')).fontSize(22).fontWeight(FontWeight.Medium)
          .fontColor([$r('app.color.on_brand')]).translate({y:-8}).hitTestBehavior(HitTestMode.None).accessibilityLevel('no')
      }.width(58).height(58)
      Stack({alignContent:Alignment.Top}){
        Column().width(56).height(52).borderRadius(26).backgroundColor($r('app.color.brand_soft'))
          .translate({y:56*this.dockIndex(this.page)}).hitTestBehavior(HitTestMode.None)
        Column({space:4}){this.tabItems()}.width(56).height(164)
      }.padding(6).borderRadius(34).backgroundColor($r('app.color.dock'))
        .backgroundBlurStyle(BlurStyle.COMPONENT_THICK,{scale:0.35})
        .shadow({radius:14,offsetY:3,color:$r('app.color.shadow')})
    }.id('book-side-dock').width(68).margin({left:14}).enabled(!this.busy)
      .transition(this.barMotion(true))
  }
  @Builder dockBackdrop(){
    // Fade scrolling content out before it meets the controls. No reserved strip when the Dock is hidden.
    Column().height(96).width('100%')
      .linearGradient({direction:GradientDirection.Bottom,colors:[[$r('app.color.paper_clear'),0],[$r('app.color.paper'),0.24]]})
      .hitTestBehavior(this.dockHidden?HitTestMode.None:HitTestMode.Block)
      .translate({y:this.dockHidden?96:0}).opacity(this.dockHidden?0:1)
      .animation({duration:this.reduceMotion?0:this.dockHidden?175:220,curve:Curve.EaseOut})
      .transition(this.barMotion(false))
  }
  @Builder floatingDock(){
    Row({space:12}){
      Stack({alignContent:Alignment.Start}){
        Column().width('33.3333%').height(52).borderRadius(26).backgroundColor($r('app.color.brand_soft'))
          .translate({x:(100*this.dockIndex(this.page))+'%'}).hitTestBehavior(HitTestMode.None)
        Row(){this.tabItems()}.width('100%').height(52)
      }.layoutWeight(1).padding(5).borderRadius(31).backgroundColor($r('app.color.dock'))
        .backgroundBlurStyle(BlurStyle.COMPONENT_THICK,{scale:0.35})
        .shadow({radius:16,offsetY:3,color:$r('app.color.shadow')})
      Stack(){
        Button('记一笔',{type:ButtonType.Capsule}).width('100%').height(58).padding({left:23,right:0}).maxFontScale(1.15)
          .fontSize(15).fontWeight(FontWeight.Medium).backgroundColor($r('app.color.brand')).fontColor($r('app.color.on_brand'))
          .onClick(()=>this.newFromDock())
        SymbolGlyph($r('sys.symbol.plus')).fontSize(18).fontWeight(FontWeight.Medium)
          .fontColor([$r('app.color.on_brand')]).translate({x:-26}).hitTestBehavior(HitTestMode.None).accessibilityLevel('no')
      }.width('28%').constraintSize({minWidth:94,maxWidth:114}).height(58).borderRadius(29)
        .shadow({radius:14,offsetY:3,color:$r('app.color.shadow')})
    }.id('book-bottom-dock').width('92%').constraintSize({maxWidth:448}).height(62).margin({bottom:12})
      .enabled(!this.busy&&!this.dockHidden)
      .hitTestBehavior(this.dockHidden?HitTestMode.None:HitTestMode.Default)
      .translate({y:this.dockHidden?90:0}).opacity(this.dockHidden?0:1)
      .animation({duration:this.reduceMotion?0:this.dockHidden?175:220,curve:Curve.EaseOut})
      .transition(this.barMotion(false))
  }
  build() {
    Column() {
      if(!this.loaded){
        Column({space:20}){Image($r('app.media.app_icon')).width(80).height(80).borderRadius(22);Text(this.error||'正在打开归账…').fontColor($r('app.color.ink'));if(!this.error){LoadingProgress().width(32).height(32)}}.layoutWeight(1).justifyContent(FlexAlign.Center)
      }else if(this.privacyBlocked){
        this.privacyShield()
      }else if(this.privateConfirmShown){
        this.privateDialogView()
      }else if(this.protectedClock){
        this.protectedClockView()
      }else{
        if(this.quickSmallWindow&&this.page!=='快捷记账'&&canShowQuickEntry(this.page)&&!this.privacyEnabled){
          Row(){
            if(this.captureAccess.captureGranted&&!this.cloudOnly){
              this.previousButton()
            }else{
              Button('快捷识别设置').quietButton().width('100%').enabled(!this.busy&&!this.transitioning)
                .onClick(()=>this.navigate('快捷记账'))
            }
          }.width('100%').padding({left:16,right:16,top:8,bottom:4})
        }
        if(this.blindPending&&this.isTab(this.page)){
          Button('核对锁定时暂存的一笔').id('privacy-review').quietButton().width('100%')
            .enabled(!this.busy).onClick(()=>this.reviewBlindEntry())
        }
        if(this.hasIncoming&&(this.isTab(this.page)||this.page==='记一笔')&&this.incomingLabel().length>0){Button(this.incomingLabel()).quietButton().width('100%').onClick(()=>this.openIncoming()).enabled(!this.busy)}
        if(this.shareIncomingError){Text(this.shareIncomingError).fontSize(13).fontColor($r('app.color.expense')).padding(8)}
        Stack({alignContent:this.sideDock?Alignment.Start:Alignment.Bottom}){ForEach([this.page],(route:string)=>{Scroll(this.scrollerFor(route)){Column(){
          if(route==='账本'){this.book();}
          else if(route==='历史流水'){this.historyPage();}
          else if(route==='已记账单'){this.postedPage();}
          else if(route==='核对退款'){this.refundPage();}
          else if(route==='统计'){this.stats();}
          else if(route==='记账日历'){this.journalCalendar();}
          else if(route==='设置'){this.settings();}
          else if(route==='资产'){this.assets();}
          else if(route==='账本管理'){this.books();}
          else if(route==='编辑分类'){this.categoryEditor();}
          else if(route==='编辑账户'){this.accountEditor();}
          else if(route==='账户转账'){this.transferEditor();}
          else if(route==='投资持仓'){this.investments();}
          else if(route==='手动报价'){this.quoteEditor();}
          else if(route==='投资记录'){this.tradeEditor();}
          else if(route==='持仓冲突核对'){this.holdingConflicts();}
          else if(route==='分红登记'){this.dividendPage();}
          else if(route==='编辑分红'){this.dividendEditor();}
          else if(route==='逆回购'){this.repoPage();}
          else if(route==='编辑逆回购'){this.repoEditor();}
          else if(route==='逆回购截图核对'){this.repoReviewPage();}
          else if(route==='导入历史'){this.importHistoryPage();}
          else if(route==='批量整理'){this.bulkPage();}
          else if(route==='高级统计'){this.advancedPage();}
          else if(route==='预算'){this.budgetPage();}
          else if(route==='周期提醒'){this.recurringPage();}
          else if(route==='分期与报销'){this.trackerPage();}
          else if(route==='存钱计划'){this.savingPage();}
          else if(route==='归账 Pro'){this.proPage();}
          else if(route==='隐私与数据'){this.privacyPage();}
          else if(route==='导出与备份'){this.exportPage();}
          else if(route==='记一笔'){this.editor();}
          else if(route==='分类'||route==='分类管理'){this.categories(route==='分类管理');}
          else if(route==='账户选择'||route==='账户管理'){this.accounts(route==='账户选择');}
          else if(route==='分类明细'){this.statisticsDetail();}
          else if(route==='家庭账本'){this.familyPage();}
          else if(route==='NAS 同步'){
            this.header('NAS 同步',true)
            Column({space:18}){
              Row({space:12}){
                Column(){this.uiGlyph('sync',22,$r('app.color.brand'))}.width(42).height(42).borderRadius(14).backgroundColor($r('app.color.brand_soft')).justifyContent(FlexAlign.Center)
                Column({space:4}){
                  Text((this.activeFamilyID?'家庭空间':'个人空间')+(this.pairedAddress?' · 已配对':' · 未配对')).fontSize(17).fontColor($r('app.color.ink')).fontWeight(FontWeight.Medium)
                  Text(this.busy?'处理中，请稍候':this.syncInfo).fontSize(13).fontColor($r('app.color.soft'))
                }.layoutWeight(1).alignItems(HorizontalAlign.Start)
              }.width('100%')
              if(this.pairedAddress){
                Button('立即同步').actionButton().width('100%').enabled(!this.busy&&this.pairedAddress===this.nasURL.trim()).onClick(()=>this.synchronize(false))
                Text('待同步 '+this.displayLedger.state.pending.length+' 项改动，包含分类、账户和流水。').fontSize(13).fontColor($r('app.color.soft')).width('100%')
              }
              Divider().color($r('app.color.divider'))
              if(this.pairedAddress&&this.pairedAddress!==this.nasURL.trim()){
                Button('恢复已配对地址').quietButton().width('100%').enabled(!this.busy).onClick(()=>{this.nasURL=this.store.connection?.baseURL||'';this.pairCode='';})
              }
              this.input({label:'NAS 地址',value:this.nasURL,change:(v:string)=>this.nasURL=v})
              if(!this.activeFamilyID&&!this.familyProfile){
              this.input({label:'面板配对码',value:this.pairCode,change:(v:string)=>this.pairCode=v})
              Button('连接 NAS').actionButton().width('100%').enabled(!this.busy&&!this.activeFamilyID&&!this.familyProfile).onClick(()=>this.synchronize(true))
              }
              Button('导入 NAS 公开 CA 证书').quietButton().width('100%').enabled(!this.busy&&this.nasURL.startsWith('https://')).onClick(()=>this.importNASCertificate())
              Text('只同步当前空间。个人账单不会自动分享到家庭。').fontSize(13).fontColor($r('app.color.faint'))
            }.glassPanel()
            if(this.pairedAddress&&this.pairedAddress===this.nasURL.trim()){this.snapshotPanel()}
          }
          else if(route==='回收站'){this.recyclePage();}
          else{this.extraPage(route);}
        }.padding({left:16,right:16,bottom:this.isTab(route)&&!this.sideDock?102:18}).width('100%').constraintSize({maxWidth:this.isTab(route)?1040:route==='记一笔'?920:710}).enabled(!this.busy)
        }.width('100%').height('100%').align(Alignment.Top).scrollBar(BarState.Off)
          .padding({left:this.sideDock&&this.isTab(route)?92:0})
          .initialOffset({yOffset:this.isTab(route)?this.offsets[this.dockIndex(route)]:0})
          .onDidScroll((x:number,y:number)=>{if(route===this.page)this.moveDock(y);})
          .onReachStart(()=>{if(route===this.page)this.revealDock();})
          .onReachEnd(()=>{if(route===this.page)this.revealDock();})
          .transition(this.routeMotion(route))},(route:string)=>route)
          if(this.isTab(this.page)){
            if(this.sideDock){this.railDock()}else{this.dockBackdrop();this.floatingDock()}
          }
          if(this.holdingTotal>0){
            Column(){this.holdingImportProgress()}.width('100%').height('100%').padding(16)
              .justifyContent(FlexAlign.Center).backgroundColor('#38081120').hitTestBehavior(HitTestMode.Default)
          }
        }.layoutWeight(1).width('100%').clip(true)
        if(this.page==='记一笔'){
          Row({space:12}){Button('取消').quietButton().backgroundColor(Color.Transparent).fontColor($r('app.color.soft')).width(80).onClick(()=>this.onBackPress()).enabled(!this.busy);Button(this.continueEntry&&this.canContinueEntry()?'保存并继续':this.editID?'保存修改':'确认入账').actionButton().layoutWeight(1).enabled(!this.busy).onClick(()=>this.save())}.padding({left:20,right:20,top:12,bottom:12}).width('100%').constraintSize({maxWidth:510}).transition(this.barMotion(false))
        }

      }
    }.height('100%').width('100%').backgroundColor($r('app.color.paper'))
      // Extend the page color behind system bars; keep controls and keyboard avoidance inside the safe area.
      .expandSafeArea([SafeAreaType.SYSTEM], [SafeAreaEdge.TOP, SafeAreaEdge.BOTTOM])
      .onAreaChange((_old:Area,current:Area)=>{
        const wide=Number(current.width)>=710&&Number(current.height)>=310;
        this.shortBookWindow=!wide&&Number(current.height)<605&&Number(current.width)>=340;
        if(this.sideDock!==wide){this.sideDock=wide;this.offsets.fill(0);this.revealDock();}
      })
  }
}
