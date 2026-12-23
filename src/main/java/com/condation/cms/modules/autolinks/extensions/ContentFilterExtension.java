package com.condation.cms.modules.autolinks.extensions;

/*-
 * #%L
 * autolinks-module
 * %%
 * Copyright (C) 2024 - 2025 CondationCMS
 * %%
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public
 * License along with this program.  If not, see
 * <http://www.gnu.org/licenses/gpl-3.0.html>.
 * #L%
 */

import com.condation.cms.api.annotations.Filter;
import com.condation.cms.api.extensions.HookSystemRegisterExtensionPoint;
import com.condation.cms.api.feature.features.CurrentNodeFeature;
import com.condation.cms.api.request.RequestContextScope;
import com.condation.cms.modules.autolinks.linking.KeywordLinkProcessor;
import com.condation.modules.api.annotation.Extension;

@Extension(HookSystemRegisterExtensionPoint.class)
public class ContentFilterExtension extends HookSystemRegisterExtensionPoint {

	@Filter(value = "system/content/filter", priority = 1000)
	public String filterContent(String content) {
		if (!RequestContextScope.REQUEST_CONTEXT.isBound()) {
			return content;
		}
		var request = getRequestContext();
		if (request == null || !request.has(CurrentNodeFeature.class)) {
			return content;
		}
		var node = request.get(CurrentNodeFeature.class).node();
		if (Boolean.TRUE.equals(node.getMetaValue("autolinks.disabled", false))) {
			return content;
		}
		var processor = getContext().get(KeywordLinkProcessor.class);
		return processor == null ? content : processor.process(content, request);
	}
}
