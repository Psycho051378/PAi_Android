package com.pai.android.agent.skills.forge

import com.pai.android.agent.skills.KeystoreSkillSigner
import com.pai.android.agent.skills.SkillSigner
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ForgeModule {

    @Binds
    @Singleton
    abstract fun bindForgeModel(impl: AiForgeModel): ForgeModel

    @Binds
    @Singleton
    abstract fun bindForgePolicy(impl: PythonForgePolicy): ForgePolicy

    @Binds
    @Singleton
    abstract fun bindForgeStore(impl: FileForgeStore): ForgeStore

    @Binds
    @Singleton
    abstract fun bindForgeResearch(impl: WebForgeResearch): ForgeResearch

    @Binds
    @Singleton
    abstract fun bindSkillSigner(impl: KeystoreSkillSigner): SkillSigner
}
