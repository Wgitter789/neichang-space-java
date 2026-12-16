export interface IslandProgress {
  level:number;experience:number;earnedExperience:number;levelStartExperience:number;nextLevelExperience:number|null;
  progress:number;qualifiedActivities:number;checkInDays:number;streak:number;unlockedElements:string[];version:number;
}
export interface IslandEvent {id:number;type:string;experience:number;businessAt:number;reason:string;createdAt:number}
export const eventLabels:Record<string,string>={STUDY:'有效自习',LOAN_CYCLE:'借还完成',ADMIN_SET_LEVEL:'管理员调整'};
