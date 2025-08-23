/*  Copyright (C) 2020-2024 Petr Vaněk

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.adapter;

import android.app.Activity;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Filter;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.R;

public class SpinnerWithIconAdapter extends ArrayAdapter<SpinnerWithIconItem> {
    private final int groupId;
    private final ArrayList<SpinnerWithIconItem> originalList;
    private final ArrayList<SpinnerWithIconItem> filteredList;
    private final LayoutInflater inflater;
    private final SpinnerWithIconFilter filter = new SpinnerWithIconFilter();

    public SpinnerWithIconAdapter(final Activity context,
                                  final int groupId,
                                  final int id,
                                  final ArrayList<SpinnerWithIconItem> list) {
        super(context, id, list);
        this.originalList = new ArrayList<>(list);
        this.filteredList = new ArrayList<>(list);
        this.inflater = (LayoutInflater) context.getSystemService(Context.LAYOUT_INFLATER_SERVICE);
        this.groupId = groupId;
    }

    @NonNull
    @Override
    public View getView(final int position,
                        View convertView,
                        @NonNull final ViewGroup parent) {
        if (convertView == null) {
            convertView = inflater.inflate(groupId, parent, false);
        }
        final ImageView imageView = convertView.findViewById(R.id.spinner_item_icon);
        imageView.setImageResource(filteredList.get(position).getImageId());
        final TextView textView = convertView.findViewById(R.id.spinner_item_text);
        textView.setText(filteredList.get(position).getText());

        return convertView;
    }

    @Override
    public View getDropDownView(final int position,
                                final View convertView,
                                @NonNull final ViewGroup parent) {
        return getView(position, convertView, parent);
    }

    @NonNull
    @Override
    public Filter getFilter() {
        return filter;
    }

    public int getItemPositionForSelection(final SpinnerWithIconItem item) {
        if (item == null) return -1;
        int index = 0;
        for (SpinnerWithIconItem listItem : filteredList) {
            if (listItem.id.equals(item.id)) {
                return index;
            }
            index++;
        }
        return -1;
    }

    private class SpinnerWithIconFilter extends Filter {
        @Override
        protected FilterResults performFiltering(final CharSequence constraint) {
            final List<SpinnerWithIconItem> suggestions = new ArrayList<>();

            //noinspection SizeReplaceableByIsEmpty
            if (constraint == null || constraint.length() == 0) {
                suggestions.addAll(originalList);
            } else {
                final String filterPattern = constraint.toString().toLowerCase().trim();
                for (SpinnerWithIconItem item : originalList) {
                    if (item.text.toLowerCase().contains(filterPattern)) {
                        suggestions.add(item);
                    }
                }
            }

            final FilterResults results = new FilterResults();
            results.values = suggestions;
            results.count = suggestions.size();
            return results;
        }

        @Override
        protected void publishResults(final CharSequence constraint,
                                      final FilterResults results) {
            clear();
            //noinspection unchecked
            addAll((Collection<? extends SpinnerWithIconItem>) results.values);
            notifyDataSetChanged();
        }
    }
}
