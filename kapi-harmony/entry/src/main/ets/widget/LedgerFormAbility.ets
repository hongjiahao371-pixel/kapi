import { FormExtensionAbility, formBindingData, formInfo } from '@kit.FormKit';
import { Want } from '@kit.AbilityKit';

/** The launcher receives only a layout choice. No account or ledger is opened here. */
export default class LedgerFormAbility extends FormExtensionAbility {
  onAddForm(want: Want): formBindingData.FormBindingData {
    const size = want.parameters?.[formInfo.FormParam.DIMENSION_KEY];
    return formBindingData.createFormBindingData({ wide: size === formInfo.FormDimension.Dimension_2_4 });
  }

  onAcquireFormState(want: Want): formInfo.FormState {
    return formInfo.FormState.READY;
  }
}
